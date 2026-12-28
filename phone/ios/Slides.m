#import "Slides.h"
#import "PosterLoader.h"
#import <CoreText/CoreText.h>
#import <ImageIO/ImageIO.h>
#include "desk.h"
#include "shell.h"

enum { W = 1920, H = 1080, LEFT = 160, PICTURE_W = 480, PICTURE_H = 720, SMALL_W = 128, SMALL_H = 72, SIGNATURE_W = 360, SIGNATURE_H = 72 };

static CGContextRef canvas(int w, int h) {
    CGColorSpaceRef space = CGColorSpaceCreateWithName(kCGColorSpaceSRGB);
    CGContextRef c = CGBitmapContextCreate(NULL, w, h, 8, 0, space, kCGImageAlphaPremultipliedLast);
    CGColorSpaceRelease(space);
    if (c) CGContextSetInterpolationQuality(c, kCGInterpolationHigh);
    return c;
}

/// Fills `in` from the middle of the picture.
static CGRect placed(CGImageRef img, CGRect in) {
    const double iw = CGImageGetWidth(img), ih = CGImageGetHeight(img), a = in.size.width / iw, b = in.size.height / ih, k = MAX(a, b);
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
    CGContextDrawImage(s, placed(img, CGRectMake(0, 0, SMALL_W, SMALL_H)), img);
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

/// Up to three lines; `draw` places them with their top at `top`, counted from below. How high they are.
static double words(CGContextRef c, NSString *text, double x, double top, double w, BOOL draw) {
    const double size = 88;
    const int most = 3;
    CTFontRef f = CTFontCreateWithName(CFSTR("BricolageGrotesque-24ptBold"), size, NULL);
    const CGFloat ink[4] = { 1, 1, 1, 1 };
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

NSData *slide_draw(NSData *file, NSString *title) {
    CGContextRef c = canvas(W, H);
    if (!c) return nil;
    CGContextSetRGBFillColor(c, 15 / 255.0, 30 / 255.0, 39 / 255.0, 1);
    CGContextFillRect(c, CGRectMake(0, 0, W, H));
    CGImageRef img = file ? picture_open(file, 1440) : NULL;
    double x = LEFT;
    if (img) {
        ground(c, img);
        const CGRect at = CGRectMake(LEFT, (H - PICTURE_H) / 2, PICTURE_W, PICTURE_H);
        CGPathRef p = CGPathCreateWithRoundedRect(at, 28, 28, NULL);
        CGContextSaveGState(c);
        CGContextAddPath(c, p);
        CGContextClip(c);
        CGContextDrawImage(c, placed(img, at), img);
        CGContextRestoreGState(c);
        CGPathRelease(p);
        CGImageRelease(img);
        x += PICTURE_W + 90;
    }
    const double w = W - LEFT - x;
    words(c, title, x, H / 2 + words(c, title, x, 0, w, NO) / 2, w, YES);
    static NSData *signature;
    static dispatch_once_t once;
    dispatch_once(&once, ^{ signature = [NSData dataWithContentsOfFile:[NSBundle.mainBundle pathForResource:@"signature" ofType:@"png"]]; });
    CGImageRef name = signature ? picture_open(signature, SIGNATURE_W) : NULL;
    if (name) CGContextDrawImage(c, CGRectMake(W - 80 - SIGNATURE_W, 60, SIGNATURE_W, SIGNATURE_H), name);
    CGImageRelease(name);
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
        if (f.count != 4) return;
        char url[2048];
        app_picture_address((uint32_t)f[0].longLongValue, (uint32_t)f[1].longLongValue, (uint32_t)f[2].longLongValue, url, sizeof url);
        NSData *jpeg = slide_draw(url[0] ? picture_file([NSURL URLWithString:@(url)]) : nil, f[3]);
        if (jpeg) desk_picture(n, jpeg.bytes, jpeg.length);
    } });
}
