#import "Slides.h"
#import "PosterLoader.h"
#import "Stage.h"
#import <CoreText/CoreText.h>
#import <ImageIO/ImageIO.h>
#include "desk.h"
#include "shell.h"

enum { W = 1920, H = 1080, PICTURE_W = 800, FADE = 420, LEFT = 120, TEXT_W = 960, SMALL_W = 128, SMALL_H = 72, SIGNATURE_W = 360, SIGNATURE_H = 72 };

static CGContextRef canvas(int w, int h) {
    CGColorSpaceRef space = CGColorSpaceCreateWithName(kCGColorSpaceSRGB);
    CGContextRef c = CGBitmapContextCreate(NULL, w, h, 8, 0, space, (CGBitmapInfo)kCGImageAlphaPremultipliedLast);
    CGColorSpaceRelease(space);
    if (c) CGContextSetInterpolationQuality(c, kCGInterpolationHigh);
    return c;
}

/// Fills `in` with the picture, cutting what is too much: from its middle, or little of it at the top.
static CGRect placed(CGImageRef img, CGRect in, double above) {
    const double iw = CGImageGetWidth(img), ih = CGImageGetHeight(img), k = MAX(in.size.width / iw, in.size.height / ih);
    return CGRectMake(CGRectGetMidX(in) - iw * k / 2, in.origin.y - (ih * k - in.size.height) * (1 - above), iw * k, ih * k);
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

/// The picture's own colours over all of it, soft, a little stronger than they are, and dark.
static void ground(CGContextRef c, CGImageRef img) {
    CGContextRef s = canvas(SMALL_W, SMALL_H);
    if (!s) return;
    CGContextDrawImage(s, CGRectMake(0, 0, SMALL_W, SMALL_H), img);
    uint8_t *p = CGBitmapContextGetData(s);
    const int row = (int)CGBitmapContextGetBytesPerRow(s);
    for (int pass = 0; pass < 3; pass++) for (int k = 0; k < 3; k++) {
        for (int y = 0; y < SMALL_H; y++) soften(p + y * row + k, SMALL_W, 4, 14);
        for (int x = 0; x < SMALL_W; x++) soften(p + x * 4 + k, SMALL_H, row, 14);
    }
    for (int y = 0; y < SMALL_H; y++) for (int x = 0; x < SMALL_W; x++) {
        uint8_t *q = p + y * row + x * 4;
        const int grey = (q[0] * 54 + q[1] * 183 + q[2] * 19) / 256;
        for (int k = 0; k < 3; k++) q[k] = (uint8_t)(MIN(MAX(grey + (q[k] - grey) * 9 / 5, 0), 255) * 2 / 5);
    }
    CGImageRef soft = CGBitmapContextCreateImage(s);
    CGContextRelease(s);
    if (!soft) return;
    CGContextDrawImage(c, CGRectMake(0, 0, W, H), soft);
    CGImageRelease(soft);
}

/// The picture at the right edge, as high as the screen, coming out of the ground at its left.
static void poster(CGContextRef c, CGImageRef img) {
    CGColorSpaceRef space = CGColorSpaceCreateDeviceGray();
    CGContextRef m = CGBitmapContextCreate(NULL, PICTURE_W, 1, 8, 0, space, (CGBitmapInfo)kCGImageAlphaNone);
    CGColorSpaceRelease(space);
    if (!m) return;
    uint8_t *p = CGBitmapContextGetData(m);
    for (int x = 0; x < PICTURE_W; x++) { const double t = MIN(x / (double)FADE, 1); p[x] = (uint8_t)(255 * t * t * (3 - 2 * t)); }
    CGImageRef mask = CGBitmapContextCreateImage(m);
    CGContextRelease(m);
    const CGRect at = CGRectMake(W - PICTURE_W, 0, PICTURE_W, H);
    CGContextSaveGState(c);
    CGContextClipToMask(c, at, mask);
    CGContextDrawImage(c, placed(img, at, 0.2), img);
    CGContextRestoreGState(c);
    CGImageRelease(mask);
}

/// The lines a text takes, at most `most`; NULL when it takes more.
static NSArray *lines(NSString *text, CFStringRef font, double size, double alpha, int most, BOOL cut) {
    CTFontRef f = CTFontCreateWithName(font, size, NULL);
    const CGFloat ink[4] = { 1, 1, 1, alpha };
    CGColorSpaceRef space = CGColorSpaceCreateWithName(kCGColorSpaceSRGB);
    CGColorRef color = CGColorCreate(space, ink);
    CGColorSpaceRelease(space);
    NSDictionary *how = @{ (id)kCTFontAttributeName : (__bridge id)f, (id)kCTForegroundColorAttributeName : (__bridge id)color, (id)kCTKernAttributeName : @(size > 60 ? -size * 0.02 : 0) };
    CFRelease(f);
    CGColorRelease(color);
    NSAttributedString *a = [[NSAttributedString alloc] initWithString:text attributes:how];
    CTTypesetterRef set = CTTypesetterCreateWithAttributedString((__bridge CFAttributedStringRef)a);
    NSMutableArray *out = [NSMutableArray array];
    CFIndex at = 0;
    const CFIndex n = (CFIndex)a.length;
    while (at < n) {
        const CFIndex count = CTTypesetterSuggestLineBreak(set, at, TEXT_W);
        const BOOL over = (int)out.count == most - 1 && at + count < n;
        if (over && !cut) { out = nil; break; }
        CTLineRef l = CTTypesetterCreateLine(set, CFRangeMake(at, over ? n - at : count));
        if (over) {
            CTLineRef d = CTLineCreateWithAttributedString((__bridge CFAttributedStringRef)[[NSAttributedString alloc] initWithString:@"…" attributes:how]), short_ = CTLineCreateTruncatedLine(l, TEXT_W, kCTLineTruncationEnd, d);
            CFRelease(d);
            if (short_) { CFRelease(l); l = short_; }
        }
        [out addObject:CFBridgingRelease(l)];
        at += count;
        if (over) break;
    }
    CFRelease(set);
    return out;
}

/// Lines one under the other, the last one's foot at `y`; where the next text above them may stand.
static double put(CGContextRef c, NSArray *all, double y, double step) {
    for (NSUInteger i = all.count; i-- > 0;) {
        CGContextSetTextPosition(c, LEFT, y);
        CTLineDraw((__bridge CTLineRef)all[i], c);
        y += step;
    }
    return y;
}

NSData *slide_draw(NSData *file, NSString *title, NSString *more) {
    CGContextRef c = canvas(W, H);
    if (!c) return nil;
    CGContextSetRGBFillColor(c, 15 / 255.0, 30 / 255.0, 39 / 255.0, 1);
    CGContextFillRect(c, CGRectMake(0, 0, W, H));
    CGImageRef img = file ? picture_open(file, 1440) : NULL;
    if (img) {
        ground(c, img);
        poster(c, img);
        CGImageRelease(img);
    }
    double y = 120;
    if (more.length) y = put(c, lines(more, CFSTR("HankenGrotesk-Regular"), 42, 0.78, 1, YES), y, 42) + 42;
    static const int sizes[] = { 136, 112, 92, 76 };
    for (int i = 0; i < 4; i++) {
        NSArray *all = lines(title, CFSTR("BricolageGrotesque-24ptBold"), sizes[i], 1, i < 2 ? 2 : 3, i == 3);
        if (all) { put(c, all, y, sizes[i] * 1.02); break; }
    }
    static NSData *signature;
    static dispatch_once_t once;
    dispatch_once(&once, ^{ signature = [NSData dataWithContentsOfFile:[NSBundle.mainBundle pathForResource:@"signature" ofType:@"png"]]; });
    CGImageRef name = signature ? picture_open(signature, SIGNATURE_W) : NULL;
    if (name) CGContextDrawImage(c, CGRectMake(LEFT - 66, H - 84 - SIGNATURE_H, SIGNATURE_W, SIGNATURE_H), name);
    CGImageRelease(name);
    CGImageRef all = CGBitmapContextCreateImage(c);
    CGContextRelease(c);
    if (!all) return nil;
    NSMutableData *out = [NSMutableData data];
    CGImageDestinationRef to = CGImageDestinationCreateWithData((__bridge CFMutableDataRef)out, CFSTR("public.jpeg"), 1, NULL);
    CGImageDestinationAddImage(to, all, (__bridge CFDictionaryRef)@{ (id)kCGImageDestinationLossyCompressionQuality : @0.9 });
    const BOOL ok = CGImageDestinationFinalize(to);
    CFRelease(to);
    CGImageRelease(all);
    return ok ? out : nil;
}

void slide_order(uint32_t n, NSData *body) {
    stage_feed_for(20); // the next one comes sooner
    static dispatch_queue_t line;
    static dispatch_once_t once;
    dispatch_once(&once, ^{ line = dispatch_queue_create("slides", DISPATCH_QUEUE_SERIAL); });
    dispatch_async(line, ^{ @autoreleasepool {
        NSArray<NSString *> *f = [[[NSString alloc] initWithData:body encoding:NSUTF8StringEncoding] componentsSeparatedByString:@"\n"];
        if (f.count != 5) return;
        char url[2048];
        app_picture_address((uint32_t)f[0].longLongValue, (uint32_t)f[1].longLongValue, (uint32_t)f[2].longLongValue, url, sizeof url);
        NSData *jpeg = slide_draw(url[0] ? picture_file([NSURL URLWithString:@(url)]) : nil, f[3], f[4]);
        if (jpeg) desk_picture(n, jpeg.bytes, jpeg.length);
    } });
}
