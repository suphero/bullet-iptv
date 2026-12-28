#import "Lists.h"
#import <CommonCrypto/CommonDigest.h>
#import <Security/Security.h>
#import "list_store.h"
#import "shell.h"
#import "Keeper.h"

// The address and the list hold the subscription: nothing of them is ever logged, and a reason is one word of ours.

enum { PIECE = 256 * 1024, MOST = 100 * 1024 * 1024 };

static NSString *hex(const uint8_t *h) {
    NSMutableString *s = [NSMutableString stringWithCapacity:64];
    for (int i = 0; i < CC_SHA256_DIGEST_LENGTH; i++) [s appendFormat:@"%02x", h[i]];
    return s;
}
static NSString *sha_of(const uint8_t *at, size_t len) {
    uint8_t h[CC_SHA256_DIGEST_LENGTH];
    CC_SHA256(at, (CC_LONG)len, h);
    return hex(h);
}
void lists_tell_sha(void) {
    size_t len;
    const uint8_t *at = list_bytes(list_version(), &len);
    if (at) link_list([@"sha\n" stringByAppendingString:sha_of(at, len)]);
}

// The address in the keychain

static NSMutableDictionary *address_query(void) {
    return [@{ (__bridge id)kSecClass: (__bridge id)kSecClassGenericPassword, (__bridge id)kSecAttrService: keeper_vault(@"list"), (__bridge id)kSecAttrAccount: @"address" } mutableCopy];
}
static void address_put(NSData *a) {
    SecItemDelete((__bridge CFDictionaryRef)address_query());
    if (!a.length) return;
    NSMutableDictionary *q = address_query();
    q[(__bridge id)kSecValueData] = a;
    q[(__bridge id)kSecAttrAccessible] = (__bridge id)kSecAttrAccessibleWhenUnlockedThisDeviceOnly;
    SecItemAdd((__bridge CFDictionaryRef)q, NULL);
}
static NSString *address_get(void) {
    NSMutableDictionary *q = address_query();
    q[(__bridge id)kSecReturnData] = @YES;
    CFTypeRef out = NULL;
    if (SecItemCopyMatching((__bridge CFDictionaryRef)q, &out) != errSecSuccess) return nil;
    return [[NSString alloc] initWithData:(__bridge_transfer NSData *)out encoding:NSUTF8StringEncoding];
}
void lists_forget_address(void) { address_put(nil); }

// A second connection to the box: raw pieces would hold up the commands on the first. Every call waits, on the mover's queue.

@interface Pipe : NSObject
- (BOOL)open:(NSArray<NSString *> *)to;
- (BOOL)send:(NSData *)body;
- (BOOL)say:(NSDictionary *)m;
- (NSData *)frame;
- (NSDictionary *)hear:(NSArray<NSString *> *)want;
- (void)close;
@end
@implementation Pipe { nw_connection_t _c; dispatch_queue_t _q; }
static BOOL wait_for(dispatch_semaphore_t s, int seconds) { return dispatch_semaphore_wait(s, dispatch_time(DISPATCH_TIME_NOW, seconds * (int64_t)NSEC_PER_SEC)) == 0; }
- (BOOL)open:(NSArray<NSString *> *)to {
    _q = dispatch_queue_create("ev.iptv.pipe", DISPATCH_QUEUE_SERIAL);
    _c = nw_connection_create(nw_endpoint_create_host(to[0].UTF8String, to[1].UTF8String), link_parameters(to[2]));
    nw_connection_set_queue(_c, _q);
    dispatch_semaphore_t ready = dispatch_semaphore_create(0);
    nw_connection_set_state_changed_handler(_c, ^(nw_connection_state_t state, nw_error_t e) { (void)e; if (state == nw_connection_state_ready) dispatch_semaphore_signal(ready); });
    nw_connection_start(_c);
    return wait_for(ready, 8) && [self say:@{ @"t": @"hello", @"token": to[3] }] && [self hear:@[ @"welcome" ]];
}
- (BOOL)send:(NSData *)body {
    const uint32_t n = CFSwapInt32HostToBig((uint32_t)body.length);
    NSMutableData *all = [NSMutableData dataWithBytes:&n length:4];
    [all appendData:body];
    dispatch_semaphore_t sent = dispatch_semaphore_create(0);
    __block BOOL ok = NO;
    dispatch_data_t d = dispatch_data_create(all.bytes, all.length, nil, DISPATCH_DATA_DESTRUCTOR_DEFAULT);
    nw_connection_send(_c, d, NW_CONNECTION_DEFAULT_MESSAGE_CONTEXT, true, ^(nw_error_t e) { ok = !e; dispatch_semaphore_signal(sent); });
    return wait_for(sent, 30) && ok;
}
- (BOOL)say:(NSDictionary *)m { return [self send:[NSJSONSerialization dataWithJSONObject:m options:0 error:nil]]; }
- (NSData *)exactly:(uint32_t)n {
    if (!n) return [NSData data];
    dispatch_semaphore_t got = dispatch_semaphore_create(0);
    __block NSData *out;
    nw_connection_receive(_c, n, n, ^(dispatch_data_t content, nw_content_context_t x, bool complete, nw_error_t e) {
        (void)x; (void)complete; (void)e;
        if (content && dispatch_data_get_size(content) == n) out = (NSData *)content;
        dispatch_semaphore_signal(got);
    });
    return wait_for(got, 30) ? out : nil;
}
- (NSData *)frame {
    NSData *h = [self exactly:4];
    if (!h) return nil;
    uint32_t n;
    [h getBytes:&n length:4];
    n = CFSwapInt32BigToHost(n);
    return n <= 1 << 20 ? [self exactly:n] : nil;
}
/// News for all phones may come in between.
- (NSDictionary *)hear:(NSArray<NSString *> *)want {
    for (;;) {
        NSData *b = [self frame];
        NSDictionary *m = b ? [NSJSONSerialization JSONObjectWithData:b options:0 error:nil] : nil;
        if (![m isKindOfClass:NSDictionary.class] || [m[@"t"] isEqual:@"no"]) return nil;
        if ([want containsObject:m[@"t"]]) return m;
    }
}
- (void)close { if (_c) nw_connection_cancel(_c); }
@end

static NSString *why_of(NSDictionary *m) { return [m[@"why"] isKindOfClass:NSString.class] ? m[@"why"] : @"io"; }

static NSString *arriving(void) { return [NSTemporaryDirectory() stringByAppendingPathComponent:@"arriving.m3u"]; }

static NSString *get(Pipe *p) {
    if (![p say:@{ @"t": @"list_get", @"from": @0 }]) return @"io";
    NSDictionary *head = [p hear:@[ @"list", @"error" ]];
    if (!head || [head[@"t"] isEqual:@"error"]) return why_of(head);
    const int64_t size = [head[@"size"] longLongValue];
    if (size <= 0 || size > MOST) return @"too_big";
    NSString *path = arriving();
    [NSFileManager.defaultManager createFileAtPath:path contents:nil attributes:@{ NSFileProtectionKey: NSFileProtectionCompleteUntilFirstUserAuthentication }];
    NSFileHandle *out = [NSFileHandle fileHandleForWritingAtPath:path];
    __block CC_SHA256_CTX sum;
    CC_SHA256_Init(&sum);
    int64_t left = size;
    while (left > 0) {
        @autoreleasepool {
            NSData *b = [p frame];
            if (!b || ![out writeData:b error:nil]) break;
            [b enumerateByteRangesUsingBlock:^(const void *at, NSRange r, BOOL *stop) { (void)stop; CC_SHA256_Update(&sum, at, (CC_LONG)r.length); }];
            left -= (int64_t)b.length;
        }
    }
    [out closeAndReturnError:nil];
    uint8_t h[CC_SHA256_DIGEST_LENGTH];
    CC_SHA256_Final(h, &sum);
    if (left != 0 || ![hex(h) isEqual:head[@"sha"]]) { [NSFileManager.defaultManager removeItemAtPath:path error:nil]; return left > 0 ? @"io" : @"cut"; }
    return shell_arrived(path, size, YES);
}

static NSString *put(Pipe *p) {
    size_t len;
    const uint8_t *at = list_bytes(list_version(), &len);
    if (!at) return @"empty";
    if (![p say:@{ @"t": @"list_put", @"size": @(len), @"sha": sha_of(at, len) }]) return @"io";
    NSDictionary *go = [p hear:@[ @"go", @"error" ]];
    if (!go || [go[@"t"] isEqual:@"error"]) return why_of(go);
    for (size_t i = 0; i < len; i += PIECE) @autoreleasepool {
        if (![p send:[NSData dataWithBytes:at + i length:MIN((size_t)PIECE, len - i)]]) return @"io";
    }
    NSDictionary *end = [p hear:@[ @"ok", @"error" ]];
    return end && [end[@"t"] isEqual:@"ok"] ? @"" : why_of(end);
}

// From the address, on Wi-Fi only

@interface Fetcher : NSObject <NSURLSessionDownloadDelegate>
@property NSString *why;
@property (readonly) dispatch_semaphore_t done;
@end
@implementation Fetcher
- (instancetype)init { if ((self = [super init])) { _done = dispatch_semaphore_create(0); _why = @"io"; } return self; }
- (void)URLSession:(NSURLSession *)s downloadTask:(NSURLSessionDownloadTask *)t didWriteData:(int64_t)b totalBytesWritten:(int64_t)n totalBytesExpectedToWrite:(int64_t)all {
    (void)s; (void)b;
    if (n > MOST || all > MOST) { self.why = @"too_big"; [t cancel]; }
}
- (void)URLSession:(NSURLSession *)s downloadTask:(NSURLSessionDownloadTask *)t didFinishDownloadingToURL:(NSURL *)at {
    (void)s;
    const NSInteger code = [t.response isKindOfClass:NSHTTPURLResponse.class] ? ((NSHTTPURLResponse *)t.response).statusCode : 0;
    if (code != 200) { self.why = code == 401 || code == 403 || code == 429 ? @"refused" : code == 404 || code == 410 ? @"not_found" : @"unavailable"; return; }
    NSString *path = arriving();
    [NSFileManager.defaultManager removeItemAtPath:path error:nil];
    if (![NSFileManager.defaultManager moveItemAtPath:at.path toPath:path error:nil]) return;
    self.why = shell_arrived(path, t.response.expectedContentLength, NO);
}
- (void)URLSession:(NSURLSession *)s task:(NSURLSessionTask *)t didCompleteWithError:(NSError *)e {
    (void)s; (void)t;
    if (e && ![self.why isEqual:@"too_big"]) {
        NSNumber *reason = e.userInfo[NSURLErrorNetworkUnavailableReasonKey];
        self.why = e.code == NSURLErrorCancelled ? @"stopped"
            : reason || e.code == NSURLErrorDataNotAllowed ? @"no_wifi"
            : e.code == NSURLErrorNotConnectedToInternet ? @"no_network"
            : e.code == NSURLErrorCannotFindHost || e.code == NSURLErrorCannotConnectToHost || e.code == NSURLErrorTimedOut ? @"unavailable" : @"io";
    }
    dispatch_semaphore_signal(self.done);
}
@end

static NSURLSession *fetching;
static BOOL stopped;

static NSString *fetch(void) {
    NSURL *url = [NSURL URLWithString:address_get() ?: @""];
    if (!url) return @"io";
    NSURLSessionConfiguration *how = NSURLSessionConfiguration.ephemeralSessionConfiguration;
    how.allowsCellularAccess = NO;
    how.allowsExpensiveNetworkAccess = NO;
    how.timeoutIntervalForRequest = 30;
    how.timeoutIntervalForResource = 600;
    how.HTTPAdditionalHeaders = @{ @"Accept-Encoding": @"identity" }; // packed, the length would say nothing about the list
    Fetcher *f = [Fetcher new];
    NSURLSession *s = [NSURLSession sessionWithConfiguration:how delegate:f delegateQueue:nil];
    @synchronized (Fetcher.class) {
        if (stopped) { [s invalidateAndCancel]; return @"stopped"; }
        fetching = s;
    }
    [[s downloadTaskWithURL:url] resume];
    dispatch_semaphore_wait(f.done, DISPATCH_TIME_FOREVER);
    [s finishTasksAndInvalidate];
    @synchronized (Fetcher.class) { fetching = nil; }
    return f.why;
}

void lists_order(uint32_t what, NSData *body) {
    static dispatch_queue_t mover;
    static dispatch_once_t once;
    dispatch_once(&once, ^{ mover = dispatch_queue_create("ev.iptv.lists", dispatch_queue_attr_make_with_qos_class(DISPATCH_QUEUE_SERIAL, QOS_CLASS_UTILITY, 0)); });
    if (what == APP_LIST_STOP) {
        @synchronized (Fetcher.class) { stopped = YES; [fetching invalidateAndCancel]; }
        return;
    }
    if (what == APP_LIST_ENTER) {
        shell_enter_address(^(NSString *a) { link_list([@"address\n" stringByAppendingString:[a stringByReplacingOccurrencesOfString:@"\n" withString:@""]]); });
        return;
    }
    if (what == APP_LIST_FETCH) @synchronized (Fetcher.class) { stopped = NO; }
    dispatch_async(mover, ^{
        if (what == APP_LIST_ADDRESS) { address_put(body); return; }
        if (what == APP_LIST_TELL) { NSString *a = address_get(); if (a) link_list([@"kept\n" stringByAppendingString:a]); return; }
        NSString *why = @"io";
        if (what == APP_LIST_FETCH) why = fetch();
        else {
            NSArray<NSString *> *to = [[[NSString alloc] initWithData:body encoding:NSUTF8StringEncoding] componentsSeparatedByString:@"\n"];
            Pipe *p = [Pipe new];
            if (to.count == 4 && [p open:to]) why = what == APP_LIST_GET ? get(p) : put(p);
            [p close];
        }
        char line[64];
        const int n = snprintf(line, sizeof line, "APP list job=%u %s", what, why.length ? why.UTF8String : "ok");
        app_note((const uint8_t *)line, (size_t)MIN(n, (int)sizeof line - 1));
        link_list([NSString stringWithFormat:@"done\n%u\n%@", what, why]);
    });
}
