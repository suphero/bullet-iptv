#import "PosterLoader.h"
#import <ImageIO/ImageIO.h>
#include "shell.h"

enum { MAX_BYTES = 5 << 20 };
/// By the two bits of the key above the entry's number: a poster, a still, a logo shown whole, a poster for a large place.
static const struct { uint16_t w, h; BOOL whole; } SHAPES[4] = { { 324, 486, NO }, { 372, 210, NO }, { 192, 120, YES }, { 540, 810, NO } };

/// Collects one response and gives up past MAX_BYTES.
@interface Fetch : NSObject <NSURLSessionDataDelegate>
@property(nonatomic) NSMutableData *body;
@property(nonatomic) NSInteger status;
@property(nonatomic) NSError *error;
@property(nonatomic) dispatch_semaphore_t done;
@end
@implementation Fetch
- (void)URLSession:(NSURLSession *)s dataTask:(NSURLSessionDataTask *)t didReceiveData:(NSData *)d {
    (void)s;
    [_body appendData:d];
    if (_body.length > MAX_BYTES) [t cancel];
}
- (void)URLSession:(NSURLSession *)s task:(NSURLSessionTask *)t didCompleteWithError:(NSError *)e {
    (void)s;
    _error = e;
    _status = [t.response isKindOfClass:NSHTTPURLResponse.class] ? ((NSHTTPURLResponse *)t.response).statusCode : 0;
    dispatch_semaphore_signal(_done);
}
@end

static NSURLSession *session(void) {
    static NSURLSession *s;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        NSURLSessionConfiguration *c = NSURLSessionConfiguration.defaultSessionConfiguration;
        c.URLCache = [[NSURLCache alloc] initWithMemoryCapacity:0 diskCapacity:200 << 20 directoryURL:nil];
        c.requestCachePolicy = NSURLRequestReturnCacheDataElseLoad;
        c.timeoutIntervalForRequest = c.timeoutIntervalForResource = 10;
        c.HTTPShouldSetCookies = NO;
        s = [NSURLSession sessionWithConfiguration:c];
    });
    return s;
}

CGImageRef picture_open(NSData *file, int most) {
    CGImageSourceRef src = CGImageSourceCreateWithData((__bridge CFDataRef)file, NULL);
    if (!src) return NULL;
    CGImageRef img = NULL;
    if (CGImageSourceGetCount(src) > 0) {
        NSDictionary *o = @{ (id)kCGImageSourceCreateThumbnailFromImageAlways : @YES,
                             (id)kCGImageSourceCreateThumbnailWithTransform : @YES,
                             (id)kCGImageSourceThumbnailMaxPixelSize : @(most) };
        img = CGImageSourceCreateThumbnailAtIndex(src, 0, (__bridge CFDictionaryRef)o);
        if (img && CGImageSourceGetStatusAtIndex(src, 0) != kCGImageStatusComplete) { CGImageRelease(img); img = NULL; }
    }
    CFRelease(src);
    return img;
}

/// Fills w x h from the middle of the picture, or shows it whole. A picture that is smaller makes them smaller. False unless the file is whole.
static BOOL draw(NSData *file, uint8_t *rgba, int *w, int *h, BOOL whole) {
    CGImageRef img = picture_open(file, MAX(*w, *h) * 2);
    if (!img) return NO;
    const double grown = MAX(*w / (double)CGImageGetWidth(img), *h / (double)CGImageGetHeight(img));
    if (!whole && grown > 1) { *w = MAX(1, (int)lround(*w / grown)); *h = MAX(1, (int)lround(*h / grown)); }
    const int W = *w, H = *h;
    CGColorSpaceRef space = CGColorSpaceCreateWithName(kCGColorSpaceSRGB);
    CGContextRef c = CGBitmapContextCreate(rgba, W, H, 8, W * 4, space, kCGImageAlphaPremultipliedLast | kCGBitmapByteOrder32Big);
    CGColorSpaceRelease(space);
    if (c) {
        CGContextSetRGBFillColor(c, 27 / 255.0, 48 / 255.0, 60 / 255.0, 1);
        CGContextFillRect(c, CGRectMake(0, 0, W, H));
        CGContextSetInterpolationQuality(c, kCGInterpolationMedium);
        double iw = CGImageGetWidth(img), ih = CGImageGetHeight(img), k = whole ? MIN(W / iw, H / ih) : MAX(W / iw, H / ih);
        CGContextDrawImage(c, CGRectMake((W - iw * k) / 2, (H - ih * k) / 2, iw * k, ih * k), img);
        CGContextRelease(c);
    }
    CGImageRelease(img);
    return c != NULL;
}

NSData *picture_file(NSURL *url) {
    if (!url) return nil;
    Fetch *f = [Fetch new];
    f.body = [NSMutableData data];
    f.done = dispatch_semaphore_create(0);
    NSURLSessionDataTask *t = [session() dataTaskWithURL:url];
    t.delegate = f;
    [t resume];
    dispatch_semaphore_wait(f.done, DISPATCH_TIME_FOREVER);
    return !f.error && f.status == 200 && f.body.length <= MAX_BYTES ? f.body : nil;
}

static NSData *fetch(uint32_t rec, uint32_t version, NSURL *url) {
    NSData *file = picture_file(url);
    const int shape = rec >> 28 & 3;
    int W = SHAPES[shape].w, H = SHAPES[shape].h;
    NSMutableData *out = [NSMutableData dataWithLength:12 + W * H * 4];
    uint8_t *b = out.mutableBytes;
    memcpy(b, &rec, 4);
    memcpy(b + 8, &version, 4);
    if (file && draw(file, b + 12, &W, &H, SHAPES[shape].whole)) {
        uint16_t size[2] = { (uint16_t)W, (uint16_t)H };
        memcpy(b + 4, size, 4);
        out.length = 12 + W * H * 4;
    } else out.length = 12;
    return out;
}

void start_posters(void (^done)(NSData *payload)) {
    for (int i = 0; i < 6; i++) {
        [NSThread detachNewThreadWithBlock:^{
            for (;;) @autoreleasepool {
                char text[2048];
                struct app_picture p = app_next_poster(text, sizeof text);
                NSData *payload = fetch(p.rec, p.version, text[0] ? [NSURL URLWithString:@(text)] : nil);
                dispatch_async(dispatch_get_main_queue(), ^{ done(payload); });
            }
        }];
    }
}
