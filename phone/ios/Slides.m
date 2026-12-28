#import "Slides.h"
#import "PosterLoader.h"
#import <CoreText/CoreText.h>
#import <ImageIO/ImageIO.h>
#include "desk.h"
#include "shell.h"

enum { W = 1920, H = 1080, LEFT = 160, PICTURE_W = 480, PICTURE_H = 720, SMALL_W = 128, SMALL_H = 72 };

static CGContextRef canvas(int w, int h) {
    CGColorSpaceRef space = CGColorSpaceCreateWithName(kCGColorSpaceSRGB);
    CGContextRef c = CGBitmapContextCreate(NULL, w, h, 8, 0, space, kCGImageAlphaPremultipliedLast);
    CGColorSpaceRelease(space);
    if (c) CGContextSetInterpolationQuality(c, kCGInterpolationHigh);
    return c;
}

/// Fills w x h from the middle of the picture, or shows it whole.
static CGRect placed(CGImageRef img, CGRect in, BOOL whole) {
    const double iw = CGImageGetWidth(img), ih = CGImageGetHeight(img), a = in.size.width / iw, b = in.size.height / ih, k = whole ? MIN(a, b) : MAX(a, b);
    return CGRectMake(CGRectGetMidX(in) - iw * k / 2, CGRectGetMidY(in) - ih * k / 2, iw * k, ih * k);
}

/// Each value becomes the mean of those up to `r` away along a line of `n`, `step` bytes apart.
static void soften(uint8_t *p, int n, int step, int r) {
    uint8_t was[SMALL_W];
    int sum = 0;
    for (int i = 0; i < n; i++) was[i] = p[i * step];
    for (int i = -r; i <= r; i++) sum += was[MIN(MAX(i, 0), n - 1)];
    for (int i = 0; i < n; i++) {
        p[i * step] = (uint8_t)(sum / (2 * r + 1));
        sum += was[MIN(i + r + 1, n - 1)] - was[MAX(i - r, 0)];
    }
}

/// The picture over all of it, soft and dark.
static void ground(CGContextRef c, CGImageRef img) {
    CGContextRef s = canvas(SMALL_W, SMALL_H);
    if (!s) return;
    CGContextDrawImage(s, placed(img, CGRectMake(0, 0, SMALL_W, SMALL_H), NO), img);
    uint8_t *p = CGBitmapContextGetData(s);
    const int row = (int)CGBitmapContextGetBytesPerRow(s);
    for (int pass = 0; pass < 3; pass++) for (int k = 0; k < 3; k++) {
        for (int y = 0; y < SMALL_H; y++) soften(p + y * row + k, SMALL_W, 4, 9);
        for (int x = 0; x < SMALL_W; x++) soften(p + x * 4 + k, SMALL_H, row, 9);
    }
    CGImageRef soft = CGBitmapContextCreateImage(s);
    CGContextRelease(s);
    if (!soft) return;
    CGContextDrawImage(c, CGRectMake(0, 0, W, H), soft);
    CGImageRelease(soft);
    CGContextSetRGBFillColor(c, 15 / 255.0, 30 / 255.0, 39 / 255.0, 0.62);
    CGContextFillRect(c, CGRectMake(0, 0, W, H));
}

/// Up to `most` lines; `draw` places them with their top at `top`, counted from below. How high they are.
static double words(CGContextRef c, NSString *text, NSString *font, double size, double alpha, int most, double x, double top, double w, BOOL draw) {
    if (!text.length) return 0;
    CTFontRef f = CTFontCreateWithName((__bridge CFStringRef)font, size, NULL);
    const CGFloat ink[4] = { 1, 1, 1, alpha };
    CGColorSpaceRef space = CGColorSpaceCreateWithName(kCGColorSpaceSRGB);
    CGColorRef color = CGColorCreate(space, ink);
    CGColorSpaceRelease(space);
    NSAttributedString *a = [[NSAttributedString alloc] initWithString:text attributes:@{ (id)kCTFontAttributeName : (__bridge id)f, (id)kCTForegroundColorAttributeName : (__bridge id)color }];
    CTTypesetterRef set = CTTypesetterCreateWithAttributedString((__bridge CFAttributedStringRef)a);
    const double line = size * 1.12;
    CFIndex at = 0;
    int n = 0;
    while (at < (CFIndex)a.length && n < most) {
        const CFIndex count = CTTypesetterSuggestLineBreak(set, at, w);
        if (draw) {
            const BOOL last = n == most - 1 && at + count < (CFIndex)a.length;
            CTLineRef l = CTTypesetterCreateLine(set, CFRangeMake(at, last ? (CFIndex)a.length - at : count));
            if (last) {
                NSAttributedString *dots = [[NSAttributedString alloc] initWithString:@"…" attributes:[a attributesAtIndex:0 effectiveRange:NULL]];
                CTLineRef d = CTLineCreateWithAttributedString((__bridge CFAttributedStringRef)dots), cut = CTLineCreateTruncatedLine(l, w, kCTLineTruncationEnd, d);
                CFRelease(d);
                if (cut) { CFRelease(l); l = cut; }
            }
            CGContextSetTextPosition(c, x, top - n * line - size * 0.92);
            CTLineDraw(l, c);
            CFRelease(l);
        }
        at += count;
        n++;
    }
    CFRelease(set);
    CGColorRelease(color);
    CFRelease(f);
    return n * line;
}

static void bar(CGContextRef c, CGRect r) {
    CGPathRef p = CGPathCreateWithRoundedRect(r, r.size.height / 2, r.size.height / 2, NULL);
    CGContextAddPath(c, p);
    CGContextFillPath(c);
    CGPathRelease(p);
}

NSData *slide_draw(NSData *file, NSArray<NSString *> *lines) {
    const BOOL whole = lines[0].intValue;
    const double part = MIN(MAX(lines[1].intValue / 1000.0, 0), 1);
    NSString *title = lines[2], *sub = lines[3];
    CGContextRef c = canvas(W, H);
    if (!c) return nil;
    CGContextSetRGBFillColor(c, 15 / 255.0, 30 / 255.0, 39 / 255.0, 1);
    CGContextFillRect(c, CGRectMake(0, 0, W, H));
    CGImageRef img = file ? picture_open(file, 1440) : NULL;
    double x = LEFT;
    if (img) {
        ground(c, img);
        const CGRect at = whole ? CGRectMake(LEFT, (H - PICTURE_W) / 2, PICTURE_W, PICTURE_W) : CGRectMake(LEFT, (H - PICTURE_H) / 2, PICTURE_W, PICTURE_H);
        CGPathRef p = CGPathCreateWithRoundedRect(at, 28, 28, NULL);
        CGContextSaveGState(c);
        CGContextAddPath(c, p);
        CGContextClip(c);
        CGContextSetRGBFillColor(c, 27 / 255.0, 48 / 255.0, 60 / 255.0, 1);
        CGContextFillRect(c, at);
        CGContextDrawImage(c, placed(img, whole ? CGRectInset(at, 40, 40) : at, whole), img);
        CGContextRestoreGState(c);
        CGPathRelease(p);
        CGImageRelease(img);
        x += PICTURE_W + 90;
    }
    const double w = W - LEFT - x, title_h = words(c, title, @"BricolageGrotesque-24ptBold", 88, 1, 3, x, 0, w, NO), sub_h = words(c, sub, @"HankenGrotesk-Regular", 44, 0.8, 1, x, 0, w, NO);
    double y = H / 2 + (title_h + (sub_h ? sub_h + 20 : 0) + (part > 0 ? 58 : 0)) / 2;
    words(c, title, @"BricolageGrotesque-24ptBold", 88, 1, 3, x, y, w, YES);
    y -= title_h;
    if (sub_h) { y -= 20; words(c, sub, @"HankenGrotesk-Regular", 44, 0.8, 1, x, y, w, YES); y -= sub_h; }
    if (part > 0) {
        CGContextSetRGBFillColor(c, 1, 1, 1, 0.25);
        bar(c, CGRectMake(x, y - 58, 640, 10));
        CGContextSetRGBFillColor(c, 1, 181 / 255.0, 71 / 255.0, 1);
        bar(c, CGRectMake(x, y - 58, MAX(640 * part, 10), 10));
    }
    CGImageRef all = CGBitmapContextCreateImage(c);
    CGContextRelease(c);
    if (!all) return nil;
    NSMutableData *out = [NSMutableData data];
    CGImageDestinationRef to = CGImageDestinationCreateWithData((__bridge CFMutableDataRef)out, CFSTR("public.jpeg"), 1, NULL);
    CGImageDestinationAddImage(to, all, (__bridge CFDictionaryRef)@{ (id)kCGImageDestinationLossyCompressionQuality : @0.86 });
    const BOOL ok = CGImageDestinationFinalize(to);
    CFRelease(to);
    CGImageRelease(all);
    return ok ? out : nil;
}

void slide_order(uint32_t n, NSData *body) {
    static dispatch_queue_t line;
    static dispatch_once_t once;
    dispatch_once(&once, ^{ line = dispatch_queue_create("slides", DISPATCH_QUEUE_SERIAL); });
    dispatch_async(line, ^{ @autoreleasepool {
        NSArray<NSString *> *f = [[[NSString alloc] initWithData:body encoding:NSUTF8StringEncoding] componentsSeparatedByString:@"\n"];
        if (f.count != 7) return;
        char url[2048];
        app_picture_address((uint32_t)f[0].longLongValue, (uint32_t)f[1].longLongValue, (uint32_t)f[2].longLongValue, url, sizeof url);
        NSData *jpeg = slide_draw(url[0] ? picture_file([NSURL URLWithString:@(url)]) : nil, [f subarrayWithRange:NSMakeRange(3, 4)]);
        if (jpeg) desk_picture(n, jpeg.bytes, jpeg.length);
    } });
}
