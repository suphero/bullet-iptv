#import "Lists.h"
#import <CommonCrypto/CommonDigest.h>
#import <Security/Security.h>
#import "guide_store.h"
#import "list_store.h"
#import "shell.h"
#import "Keeper.h"

// The address and the list hold the subscription: nothing of them is ever logged, and a reason is one word of ours.

enum { PIECE = 256 * 1024, MOST = 100 * 1024 * 1024, MOST_GUIDE = 8 * 1024 * 1024, COVERS_S = 15 };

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

// The addresses in the keychain: one of each list, some of the guide, one a line

static NSMutableDictionary *address_query(NSString *what, uint32_t place) {
    return [@{ (__bridge id)kSecClass: (__bridge id)kSecClassGenericPassword, (__bridge id)kSecAttrService: keeper_vault(what), (__bridge id)kSecAttrAccount: keeper_named(@"address", place) } mutableCopy];
}
static void address_put(NSString *what, uint32_t place, NSData *a) {
    SecItemDelete((__bridge CFDictionaryRef)address_query(what, place));
    if (!a.length) return;
    NSMutableDictionary *q = address_query(what, place);
    q[(__bridge id)kSecValueData] = a;
    q[(__bridge id)kSecAttrAccessible] = (__bridge id)kSecAttrAccessibleWhenUnlockedThisDeviceOnly;
    SecItemAdd((__bridge CFDictionaryRef)q, NULL);
}
static NSString *address_get(NSString *what, uint32_t place) {
    NSMutableDictionary *q = address_query(what, place);
    q[(__bridge id)kSecReturnData] = @YES;
    CFTypeRef out = NULL;
    if (SecItemCopyMatching((__bridge CFDictionaryRef)q, &out) != errSecSuccess) return nil;
    return [[NSString alloc] initWithData:(__bridge_transfer NSData *)out encoding:NSUTF8StringEncoding];
}
void lists_forget_address(void) {
    // Of every list there ever was: without an account the query means all of them.
    for (NSString *what in @[@"list", @"guide"]) {
        NSMutableDictionary *q = address_query(what, 1);
        [q removeObjectForKey:(__bridge id)kSecAttrAccount];
#if TARGET_OS_OSX
        q[(__bridge id)kSecMatchLimit] = (__bridge id)kSecMatchLimitAll;
#endif
        SecItemDelete((__bridge CFDictionaryRef)q);
    }
}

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

/// Asks for a file, whose answer is a `kind`, and writes it to path. Why not, or "".
static NSString *receive(Pipe *p, NSDictionary *ask, NSString *kind, NSString *path, int64_t most) {
    if (![p say:ask]) return @"io";
    NSDictionary *head = [p hear:@[ kind, @"error" ]];
    if (!head || [head[@"t"] isEqual:@"error"]) return why_of(head);
    const int64_t size = [head[@"size"] longLongValue];
    if (size <= 0 || size > most) return @"too_big";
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
    return @"";
}
static NSString *get(Pipe *p, uint32_t place) {
    NSString *path = arriving(), *why = receive(p, @{ @"t": @"list_get", @"from": @0 }, @"list", path, MOST);
    // Whole by its hash, so its length is the announced one.
    return why.length ? why : shell_arrived(path, (int64_t)[NSFileManager.defaultManager attributesOfItemAtPath:path error:nil].fileSize, YES, place, nil);
}

// The programme guide

/// The guide that a list names itself, or that came from the box, stays with that list; the one from the kept addresses is for all.
static NSString *guide_file(uint32_t place) { return [keeper_support() stringByAppendingPathComponent:[NSString stringWithFormat:@"guide-%u.bin", place]]; }
static NSString *guide_of_all(void) { return [keeper_support() stringByAppendingPathComponent:@"guide.bin"]; }

static NSString *why_no_guide(enum guide_verdict v) { return v == GUIDE_OK ? @"" : v == GUIDE_NOT_A_GUIDE ? @"not_a_guide" : v == GUIDE_CUT ? @"cut" : v == GUIDE_TOO_BIG ? @"too_big" : @"io"; }
static void tell_guide(void) {
    NSData *small = [NSData dataWithContentsOfFile:guide_file(keeper_place())] ?: [NSData dataWithContentsOfFile:guide_of_all()];
    if (!small.length) return;
    link_list([@"guide_sha\n" stringByAppendingString:sha_of(small.bytes, small.length)]);
    shell_guide(small);
}
static NSString *get_guide(Pipe *p) {
    const uint32_t place = keeper_place();
    NSString *path = [NSTemporaryDirectory() stringByAppendingPathComponent:@"arriving.guide"], *why = receive(p, @{ @"t": @"guide_get" }, @"guide", path, MOST_GUIDE);
    if (!why.length) why = why_no_guide(guide_take(path.fileSystemRepresentation, guide_file(place).fileSystemRepresentation));
    [NSFileManager.defaultManager removeItemAtPath:path error:nil];
    if (!why.length) tell_guide();
    return why;
}

/// With a name the box gets it as a new list.
static NSString *put(Pipe *p, NSString *name) {
    size_t len;
    const uint8_t *at = list_bytes(list_version(), &len);
    if (!at) return @"empty";
    NSMutableDictionary *what = [@{ @"t": @"list_put", @"size": @(len), @"sha": sha_of(at, len) } mutableCopy];
    if (name.length) what[@"name"] = name;
    if (![p say:what]) return @"io";
    NSDictionary *go = [p hear:@[ @"go", @"error" ]];
    if (!go || [go[@"t"] isEqual:@"error"]) return why_of(go);
    for (size_t i = 0; i < len; i += PIECE) @autoreleasepool {
        if (![p send:[NSData dataWithBytes:at + i length:MIN((size_t)PIECE, len - i)]]) return @"io";
    }
    NSDictionary *end = [p hear:@[ @"ok", @"error" ]];
    return end && [end[@"t"] isEqual:@"ok"] ? @"" : why_of(end);
}

// From an address

@interface Fetcher : NSObject <NSURLSessionDownloadDelegate>
@property NSString *why;
/// Where the file goes, and what is done with it then: why it was not taken, or "".
@property NSString *path;
@property (copy) NSString *(^take)(int64_t announced);
@property (readonly) dispatch_semaphore_t done;
/// By what its sender tells this file from an older one; empty when it does not say.
@property (copy) NSString *mark;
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
    NSHTTPURLResponse *said = (NSHTTPURLResponse *)t.response;
    self.mark = [said valueForHTTPHeaderField:@"ETag"] ?: [said valueForHTTPHeaderField:@"Last-Modified"] ?: @"";
    if (!self.path) { self.why = @""; return; }
    [NSFileManager.defaultManager removeItemAtPath:self.path error:nil];
    if (![NSFileManager.defaultManager moveItemAtPath:at.path toPath:self.path error:nil]) return;
    self.why = self.take(t.response.expectedContentLength);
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
/// The mark of the last file. Only the mover's thread reads and writes it.
static NSString *last_mark;

/// far: on a network that costs something too. Waits. Without a path it only asks for the mark.
static NSString *download_within(int seconds, NSString *address, NSString *path, BOOL far, NSString *(^take)(int64_t announced)) {
    last_mark = @"";
    NSURL *url = [NSURL URLWithString:address ?: @""];
    if (!url) return @"io";
    NSURLSessionConfiguration *how = NSURLSessionConfiguration.ephemeralSessionConfiguration;
    how.allowsCellularAccess = far;
    how.allowsExpensiveNetworkAccess = far;
    how.timeoutIntervalForRequest = MIN(30, seconds);
    how.timeoutIntervalForResource = seconds;
    how.HTTPAdditionalHeaders = @{ @"Accept-Encoding": @"identity" }; // packed, the length would say nothing about the file
    Fetcher *f = [Fetcher new];
    f.path = path;
    f.take = take;
    NSURLSession *s = [NSURLSession sessionWithConfiguration:how delegate:f delegateQueue:nil];
    @synchronized (Fetcher.class) {
        if (stopped) { [s invalidateAndCancel]; return @"stopped"; }
        fetching = s;
    }
    NSMutableURLRequest *ask = [NSMutableURLRequest requestWithURL:url];
    if (!path) ask.HTTPMethod = @"HEAD";
    [[s downloadTaskWithRequest:ask] resume];
    dispatch_semaphore_wait(f.done, DISPATCH_TIME_FOREVER);
    [s finishTasksAndInvalidate];
    @synchronized (Fetcher.class) { fetching = nil; }
    last_mark = f.mark ?: @"";
    return f.why;
}
static NSString *download(NSString *address, NSString *path, BOOL far, NSString *(^take)(int64_t announced)) { return download_within(600, address, path, far, take); }

typedef size_t (*asks)(const uint8_t *address, size_t len, uint8_t *out, size_t cap);
/// Another question to the account behind a list's address; nil when it has none.
static NSString *account_url(asks what, NSString *address) {
    NSData *a = [address dataUsingEncoding:NSUTF8StringEncoding];
    uint8_t out[8192];
    const size_t len = a ? what(a.bytes, a.length, out, sizeof out) : 0;
    return len ? [[NSString alloc] initWithBytes:out length:len encoding:NSUTF8StringEncoding] : nil;
}
/// The list, and then one small request for the covers of its series. Without them it is as good.
static NSString *fetch(uint32_t place) {
    NSString *path = arriving(), *address = address_get(@"list", place);
    __block int64_t size = -1;
    NSString *why = download(address, path, NO, ^(int64_t announced) { size = announced; return @""; });
    NSString *ask = why.length ? nil : account_url(list_covers_url, address), *answer = ask ? [NSTemporaryDirectory() stringByAppendingPathComponent:@"arriving.covers"] : nil;
    if (ask) {
        [NSFileManager.defaultManager removeItemAtPath:answer error:nil];
        if ([download_within(COVERS_S, ask, answer, NO, ^(int64_t announced) { (void)announced; return @""; }) isEqual:@"stopped"]) why = @"stopped";
    }
    if (!why.length) why = shell_arrived(path, size, NO, place, answer);
    [NSFileManager.defaultManager removeItemAtPath:path error:nil];
    if (answer) [NSFileManager.defaultManager removeItemAtPath:answer error:nil];
    return why;
}
// What the senders of the kept addresses said to tell their files from others, behind a mark of the addresses and the time.
// The addresses are not to be told from it.
static NSString *mark_file(void) { return [keeper_support() stringByAppendingPathComponent:@"guide-marks.plist"]; }
static NSString *mark_of(NSArray<NSString *> *all) {
    uint32_t h = 5381;
    const char *c = [all componentsJoinedByString:@"\n"].UTF8String;
    for (; c && *c; c++) h = h * 33 + (uint8_t)*c;
    return [NSString stringWithFormat:@"%u", h];
}
static void keep_marks(NSArray<NSString *> *all, NSArray<NSString *> *marks) {
    [@{ @"of": mark_of(all), @"at": NSDate.date, @"marks": marks } writeToURL:[NSURL fileURLWithPath:mark_file()] error:nil];
}
/// nil when the files have to be fetched anyway: others, a day old, or gone.
static NSArray<NSString *> *kept_marks(NSArray<NSString *> *all) {
    NSDictionary *m = [NSDictionary dictionaryWithContentsOfURL:[NSURL fileURLWithPath:mark_file()] error:nil];
    NSDate *at = m[@"at"];
    const NSTimeInterval age = at ? -at.timeIntervalSinceNow : -1;
    return age >= 0 && age < 86400 && [m[@"of"] isEqual:mark_of(all)] && [NSFileManager.defaultManager fileExistsAtPath:guide_of_all()] ? m[@"marks"] : nil;
}
/// "look" first: only when there is something new. "early": nobody can say, and the last files are less than a day old.
/// own: the addresses that the list names; empty: the kept ones. "past N" before them: that many seconds of what is over are kept too.
static NSString *fetch_guide(NSString *own) {
    const uint32_t place = keeper_place();
    uint64_t past = 0;
    const BOOL look = [own hasPrefix:@"look\n"];
    if (look) own = [own substringFromIndex:5];
    if ([own hasPrefix:@"past "]) {
        NSRange end = [own rangeOfString:@"\n"];
        past = (uint64_t)MAX(0, [own substringFromIndex:5].longLongValue);
        own = end.length ? [own substringFromIndex:NSMaxRange(end)] : @"";
    }
    NSArray<NSString *> *all = [[own isEqual:@"own"] ? address_get(@"guide", place) ?: @"" : own.length ? own : address_get(@"guide", 1) ?: @"" componentsSeparatedByString:@"\n"];
    NSArray<NSString *> *old = look ? kept_marks(all) : nil;
    if (old && (old.count != all.count || [old containsObject:@""])) return @"early";
    if (old) {
        NSUInteger same = 0;
        while (same < all.count) {
            NSString *w = download(all[same], nil, YES, nil);
            if ([w isEqual:@"stopped"]) return w;
            if (w.length || ![last_mark isEqual:old[same]]) break;
            same++;
        }
        if (same == all.count) return @"";
    }
    NSMutableArray<NSString *> *files = [NSMutableArray array], *marks = [NSMutableArray array];
    NSString *missing = @"", *why = @"";
    for (NSUInteger i = 0; i < all.count && i < 4; i++) @autoreleasepool {
        NSString *path = [NSTemporaryDirectory() stringByAppendingPathComponent:[NSString stringWithFormat:@"arriving-%lu.xml", (unsigned long)i]];
        NSString *w = download(all[i], path, YES, ^(int64_t announced) { (void)announced; return @""; });
        if ([w isEqual:@"stopped"]) { why = w; break; }
        [marks addObject:last_mark];
        if (!w.length) [files addObject:path];
        else if (!missing.length) missing = [w isEqual:@"no_wifi"] ? @"no_network" : w;
    }
    if (!why.length && !files.count) why = missing;
    if (!why.length) {
        const char *f[4];
        for (NSUInteger i = 0; i < files.count; i++) f[i] = files[i].fileSystemRepresentation;
        why = why_no_guide(guide_make(f, files.count, (uint64_t)NSDate.date.timeIntervalSince1970, past, (own.length ? guide_file(place) : guide_of_all()).fileSystemRepresentation));
        if (!why.length && !own.length) { [NSFileManager.defaultManager removeItemAtPath:guide_file(place) error:nil]; keep_marks(all, missing.length ? @[] : marks); }
        if (!why.length) { tell_guide(); why = missing.length ? [@"\n" stringByAppendingString:missing] : @""; }
    }
    for (NSString *f in files) [NSFileManager.defaultManager removeItemAtPath:f error:nil];
    return why;
}

/// Asks an account when it ends: one small request, on any network. With "kind" behind the place it only tells whether it is one.
static NSString *ask_ends(uint32_t place, BOOL kind) {
    NSString *to = account_url(list_ends_url, address_get(@"list", place));
    if (kind) { link_list([NSString stringWithFormat:@"ends\n%u\nkind\n%d", place, to != nil]); return @""; }
    if (!to) return @"odd";
    NSString *path = [NSTemporaryDirectory() stringByAppendingPathComponent:@"arriving.ends"];
    __block uint64_t at = LIST_ENDS_ODD;
    NSString *why = download(to, path, YES, ^(int64_t announced) {
        (void)announced;
        NSData *d = [NSData dataWithContentsOfFile:path];
        if (d.length && d.length <= 1 << 16) at = list_ends_in(d.bytes, d.length);
        return at == LIST_ENDS_ODD ? @"odd" : at == LIST_ENDS_REFUSED ? @"refused" : @"";
    });
    [NSFileManager.defaultManager removeItemAtPath:path error:nil]; // it repeats the user name and the password
    if (!why.length) link_list([NSString stringWithFormat:@"ends\n%u\n%llu", place, at]);
    return why;
}

static dispatch_queue_t the_mover(void) {
    static dispatch_queue_t mover;
    static dispatch_once_t once;
    dispatch_once(&once, ^{ mover = dispatch_queue_create("ev.iptv.lists", dispatch_queue_attr_make_with_qos_class(DISPATCH_QUEUE_SERIAL, QOS_CLASS_UTILITY, 0)); });
    return mover;
}
void lists_show_guide(void) { dispatch_async(the_mover(), ^{ tell_guide(); }); }
void lists_change_guide(uint32_t before) {
    dispatch_async(the_mover(), ^{
        // Without kept addresses the one guide there was belongs to the list that names it.
        NSFileManager *f = NSFileManager.defaultManager;
        if (!address_get(@"guide", 1)) {
            if ([f fileExistsAtPath:guide_file(before)]) [f removeItemAtPath:guide_of_all() error:nil];
            else [f moveItemAtPath:guide_of_all() toPath:guide_file(before) error:nil];
        }
        tell_guide();
    });
}

void lists_order(uint32_t what, NSData *body) {
    if (what == APP_LIST_STOP || what == APP_GUIDE_STOP) {
        @synchronized (Fetcher.class) { stopped = YES; [fetching invalidateAndCancel]; }
        return;
    }
    if (what == APP_LIST_ENTER && body.length) {
        shell_enter_account(^(NSString *a) { link_list([@"account\n" stringByAppendingString:a]); });
        return;
    }
    if (what == APP_LIST_ENTER) {
        shell_enter_address(@"list_address", @"address_help", ^(NSString *a) { link_list([@"address\n" stringByAppendingString:[a stringByReplacingOccurrencesOfString:@"\n" withString:@""]]); });
        return;
    }
    if (what == APP_LIST_NAME) {
        shell_enter_name(@"list_name", [[NSString alloc] initWithData:body encoding:NSUTF8StringEncoding], ^(NSString *a) { link_list([@"name\n" stringByAppendingString:a]); });
        return;
    }
    if (what == APP_GUIDE_ENTER) {
        shell_enter_address(@"guide_address", @"guide_help", ^(NSString *a) { link_list([@"guide_address\n" stringByAppendingString:a]); });
        return;
    }
    if (what == APP_LIST_FETCH || what == APP_GUIDE_FETCH || what == APP_LIST_ENDS) @synchronized (Fetcher.class) { stopped = NO; }
    NSString *text = [[NSString alloc] initWithData:body encoding:NSUTF8StringEncoding] ?: @"";
    const uint32_t place = (uint32_t)text.intValue; // of the orders that begin with one
    if (what == APP_LIST_PLACE) { keeper_put_next(place); return; }
    dispatch_async(the_mover(), ^{
        if (what == APP_LIST_ADDRESS || (what == APP_LIST_GUIDE && place > 1)) { // the first place has the guide of all
            const NSRange end = [text rangeOfString:@"\n"];
            if (end.length) address_put(what == APP_LIST_GUIDE ? @"guide" : @"list", place, [[text substringFromIndex:NSMaxRange(end)] dataUsingEncoding:NSUTF8StringEncoding]);
            return;
        }
        if (what == APP_LIST_DROP) {
            keeper_drop(place);
            address_put(@"list", place, nil);
            if (place > 1) address_put(@"guide", place, nil);
            [NSFileManager.defaultManager removeItemAtPath:guide_file(place) error:nil];
            return;
        }
        if (what == APP_GUIDE_ADDRESS) { address_put(@"guide", 1, body); return; }
        if (what == APP_LIST_TELL) { NSString *a = address_get(@"list", place); if (a) link_list([@"kept\n" stringByAppendingString:a]); return; }
        if (what == APP_GUIDE_TELL) { NSString *a = address_get(@"guide", 1); if (a) link_list([@"guide_kept\n" stringByAppendingString:a]); return; }
        if (what == APP_LIST_ENDS && [text hasSuffix:@"\nkind"]) { ask_ends(place, YES); return; }
        NSString *why = @"io";
        if (what == APP_LIST_ENDS) why = ask_ends(place, NO);
        else if (what == APP_LIST_FETCH) why = fetch(place);
        else if (what == APP_LIST_USE) why = keeper_use(place);
        else if (what == APP_GUIDE_FETCH) why = fetch_guide(text);
        else {
            NSArray<NSString *> *to = [text componentsSeparatedByString:@"\n"];
            Pipe *p = [Pipe new];
            if (to.count >= 4 && [p open:to]) why = what == APP_GUIDE_GET ? get_guide(p) : to.count < 5 ? why : what == APP_LIST_GET ? get(p, (uint32_t)to[4].intValue) : put(p, to[4]);
            [p close];
        }
        char line[64];
        const int n = snprintf(line, sizeof line, "APP list job=%u %s", what, why.length ? [why stringByReplacingOccurrencesOfString:@"\n" withString:@" but "].UTF8String : "ok");
        app_note((const uint8_t *)line, (size_t)MIN(n, (int)sizeof line - 1));
        link_list([NSString stringWithFormat:@"done\n%u\n%@", what, why]);
    });
}
