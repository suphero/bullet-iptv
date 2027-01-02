#import "Words.h"
#import "BoxLink.h"
#import "Lock.h"
#import "Keeper.h"
#import "Own.h"
#import "Bars.h"
#import "Cast.h"
#import "Slides.h"
#import "Lists.h"
#import <CommonCrypto/CommonDigest.h>
#import <Network/Network.h>
#import <Security/Security.h>
#include <arpa/inet.h>
#include <dns_sd.h>
#include "shell.h"

static void (^deliver)(int code, NSData *data);
static nw_connection_t connection;
static uint32_t connection_gen;
static dispatch_source_t ticker;

static void post(uint8_t kind, uint32_t gen, NSData *body) {
    NSMutableData *d = [NSMutableData dataWithBytes:&kind length:1];
    [d appendBytes:&gen length:4];
    if (body) [d appendData:body];
    dispatch_async(dispatch_get_main_queue(), ^{ deliver(APP_LINK, d); });
}
static void post_text(uint8_t kind, NSString *text) { post(kind, 0, [text dataUsingEncoding:NSUTF8StringEncoding]); }

/// One tick a second for Blood's own waiting: a box that does not answer, the countdown to the next episode.
static void start_ticks(void) {
    if (ticker) return;
    ticker = dispatch_source_create(DISPATCH_SOURCE_TYPE_TIMER, 0, 0, dispatch_get_main_queue());
    dispatch_source_set_timer(ticker, dispatch_time(DISPATCH_TIME_NOW, NSEC_PER_SEC), NSEC_PER_SEC, NSEC_PER_SEC / 10);
    dispatch_source_set_event_handler(ticker, ^{ post(APP_LINK_TICK, 0, nil); });
    dispatch_resume(ticker);
}

// The vault

static NSMutableDictionary *vault_query(void) {
    return [@{ (__bridge id)kSecClass: (__bridge id)kSecClassGenericPassword, (__bridge id)kSecAttrService: keeper_vault(@"box"), (__bridge id)kSecAttrAccount: @"box" } mutableCopy];
}
/// The buttons on the lock screen need it while the phone is locked. The lists' addresses do not, and stay stricter.
#define VAULT_OPEN (__bridge id)kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
static void vault_put(NSData *box) {
    SecItemDelete((__bridge CFDictionaryRef)vault_query());
    if (!box) return;
    NSMutableDictionary *q = vault_query();
    q[(__bridge id)kSecValueData] = box;
    q[(__bridge id)kSecAttrAccessible] = VAULT_OPEN;
    const OSStatus s = SecItemAdd((__bridge CFDictionaryRef)q, NULL);
    if (s != errSecSuccess) {
        char line[48];
        const int n = snprintf(line, sizeof line, "APP vault put=%d", (int)s);
        app_note((const uint8_t *)line, (size_t)n);
    }
}
// Favourites, hidden groups and places. Names of films are in it, so it stays on this phone and out of the log.
static NSURL *house_file(void) {
    [NSFileManager.defaultManager createDirectoryAtPath:keeper_support() withIntermediateDirectories:YES attributes:nil error:nil];
    return [NSURL fileURLWithPath:[keeper_support() stringByAppendingPathComponent:@"house.json"]];
}
/// And how many minutes east of UTC it is here.
static NSData *time_of_day(void) { return [[NSString stringWithFormat:@"%lld %ld", (long long)(NSDate.date.timeIntervalSince1970 * 1000), (long)(NSTimeZone.localTimeZone.secondsFromGMT / 60)] dataUsingEncoding:NSUTF8StringEncoding]; }
static void house_put(NSData *body) {
    static dispatch_queue_t files; static dispatch_once_t once;
    dispatch_once(&once, ^{ files = dispatch_queue_create("ev.iptv.house", DISPATCH_QUEUE_SERIAL); });
    dispatch_async(files, ^{ if (![body writeToURL:house_file() options:NSDataWritingAtomic error:nil]) NSLog(@"APP house not kept"); });
}

NSData *vault_get(void) {
    // The keychain outlives the app: what an earlier installation left there is not ours.
    NSUserDefaults *d = NSUserDefaults.standardUserDefaults;
    if (![d boolForKey:@"installed"]) {
        vault_put(nil);
        lists_forget_address();
        [d setBool:YES forKey:@"installed"];
        return nil;
    }
    NSMutableDictionary *q = vault_query();
    q[(__bridge id)kSecReturnData] = @YES;
    CFTypeRef out = NULL;
    return SecItemCopyMatching((__bridge CFDictionaryRef)q, &out) == errSecSuccess ? (__bridge_transfer NSData *)out : nil;
}

/// Earlier versions kept the box where nobody can read it while the phone is locked. It is changed in its place, never taken out:
/// when that fails, the pairing is as it was and the next start tries again.
static void vault_move(void) {
    NSMutableDictionary *q = vault_query();
    q[(__bridge id)kSecReturnAttributes] = @YES;
    CFTypeRef out = NULL;
    if (SecItemCopyMatching((__bridge CFDictionaryRef)q, &out) != errSecSuccess) return;
    NSDictionary *is = (__bridge_transfer NSDictionary *)out;
    if (![is[(__bridge id)kSecAttrAccessible] isEqual:(__bridge id)kSecAttrAccessibleWhenUnlockedThisDeviceOnly]) return; // the Mac's keychain knows no such thing
    const OSStatus s = SecItemUpdate((__bridge CFDictionaryRef)vault_query(), (__bridge CFDictionaryRef)@{ (__bridge id)kSecAttrAccessible: VAULT_OPEN });
    char line[48];
    const int n = snprintf(line, sizeof line, "APP vault move=%d", (int)s);
    app_note((const uint8_t *)line, (size_t)n);
}

// The connection. All of this runs on the main queue; Network does its work on its own threads.

static NSString *print_of(sec_trust_t t) {
    SecTrustRef trust = sec_trust_copy_ref(t);
    NSArray *chain = (__bridge_transfer NSArray *)SecTrustCopyCertificateChain(trust);
    CFRelease(trust);
    if (!chain.count) return nil;
    NSData *der = (__bridge_transfer NSData *)SecCertificateCopyData((__bridge SecCertificateRef)chain[0]);
    uint8_t h[CC_SHA256_DIGEST_LENGTH];
    CC_SHA256(der.bytes, (CC_LONG)der.length, h);
    NSString *b = [[NSData dataWithBytes:h length:sizeof h] base64EncodedStringWithOptions:0];
    b = [[b stringByReplacingOccurrencesOfString:@"+" withString:@"-"] stringByReplacingOccurrencesOfString:@"/" withString:@"_"];
    return [b stringByReplacingOccurrencesOfString:@"=" withString:@""];
}

// Whether the system lets this app see the home's network. iOS refuses already the search (see ask_network); a Mac lets
// the search through and refuses only the connections.

static nw_connection_t watch; // waits where a connection was refused, and is ready once the person allows it
void link_waits(nw_connection_t c) {
    nw_path_t path = nw_connection_copy_current_path(c);
    if (watch || !path || nw_path_get_unsatisfied_reason(path) != nw_path_unsatisfied_reason_local_network_denied) return;
    nw_connection_t mine = nw_connection_create(nw_connection_copy_endpoint(c), nw_parameters_create_secure_udp(NW_PARAMETERS_DISABLE_PROTOCOL, NW_PARAMETERS_DEFAULT_CONFIGURATION)); // nothing is ever sent
    watch = mine;
    nw_connection_set_queue(mine, dispatch_get_main_queue());
    nw_connection_set_state_changed_handler(mine, ^(nw_connection_state_t state, nw_error_t error) {
        (void)error;
        if (mine != watch || (state != nw_connection_state_ready && state != nw_connection_state_failed)) return;
        nw_connection_cancel(mine);
        watch = nil;
        if (state == nw_connection_state_ready) { app_note((const uint8_t *)"APP network allowed", 19); post(APP_LINK_NETWORK, 0, nil); }
    });
    nw_connection_start(mine);
    app_note((const uint8_t *)"APP network refused", 19);
    post(APP_LINK_NETWORK, 1, nil);
}

static void hang_up(void) {
    if (connection) nw_connection_cancel(connection);
    connection = nil;
}

static void hear(nw_connection_t c, uint32_t gen) {
    nw_connection_receive(c, 1, 1 << 16, ^(dispatch_data_t content, nw_content_context_t context, bool complete, nw_error_t error) {
        (void)context;
        if (c != connection) return;
        if (content) post(APP_LINK_BYTES, gen, (NSData *)content);
        if (error || complete) { hang_up(); post(APP_LINK_CLOSED, gen, nil); return; }
        hear(c, gen);
    });
}

nw_parameters_t link_parameters(NSString *print) {
    return nw_parameters_create_secure_tcp(^(nw_protocol_options_t tls) {
        sec_protocol_options_t sec = nw_tls_copy_sec_protocol_options(tls);
        sec_protocol_options_set_min_tls_protocol_version(sec, tls_protocol_version_TLSv12);
        // The box signs its own certificate: it is known by its hash alone, never by name or date.
        sec_protocol_options_set_verify_block(sec, ^(sec_protocol_metadata_t m, sec_trust_t trust, sec_protocol_verify_complete_t done) {
            (void)m;
            done([print_of(trust) isEqualToString:print]);
        }, dispatch_get_main_queue());
    }, ^(nw_protocol_options_t tcp) { nw_tcp_options_set_no_delay(tcp, true); });
}
static void dial(uint32_t gen, NSString *host, NSString *port, NSString *print) {
    hang_up();
    nw_parameters_t how = link_parameters(print);
    nw_connection_t c = nw_connection_create(nw_endpoint_create_host(host.UTF8String, port.UTF8String), how);
    connection = c;
    connection_gen = gen;
    nw_connection_set_queue(c, dispatch_get_main_queue());
    nw_connection_set_state_changed_handler(c, ^(nw_connection_state_t state, nw_error_t error) {
        if (c != connection) return;
        if (state == nw_connection_state_ready) { post(APP_LINK_CONNECTED, gen, nil); hear(c, gen); return; }
        if (state == nw_connection_state_waiting) link_waits(c);
        // Waiting may be the question about the local network being on the screen; a refusal is final.
        const BOOL refused = state == nw_connection_state_waiting && error && nw_error_get_error_domain(error) == nw_error_domain_posix
            && nw_error_get_error_code(error) == ECONNREFUSED;
        const BOOL tls = state == nw_connection_state_waiting && error && nw_error_get_error_domain(error) == nw_error_domain_tls;
        if (state == nw_connection_state_failed || refused || tls) { hang_up(); post(APP_LINK_CLOSED, gen, nil); }
    });
    nw_connection_start(c);
    start_ticks();
}

// The browsers below only stay silent when the system hides the home's network from this app.

static nw_browser_t probe;
static void ask_network(void) {
    if (probe) nw_browser_cancel(probe);
    nw_parameters_t how = nw_parameters_create();
    nw_browser_t mine = nw_browser_create(nw_browse_descriptor_create_bonjour_service("_iptvbox._tcp", "local."), how);
    probe = mine;
    __block BOOL refused = NO;
    nw_browser_set_queue(mine, dispatch_get_main_queue());
    nw_browser_set_state_changed_handler(mine, ^(nw_browser_state_t state, nw_error_t error) {
        if (mine != probe) return;
        const int code = error && nw_error_get_error_domain(error) == nw_error_domain_dns ? nw_error_get_error_code(error) : 0;
        char line[48];
        const int n = snprintf(line, sizeof line, "APP network state=%d code=%d", (int)state, code);
        app_note((const uint8_t *)line, (size_t)n);
        if (code == kDNSServiceErr_PolicyDenied) { refused = YES; post(APP_LINK_NETWORK, 1, nil); }
        else if (state == nw_browser_state_ready) { refused = NO; if (!watch) post(APP_LINK_NETWORK, 0, nil); }
    });
    nw_browser_start(mine);
    // A refused one stays: it tells when the person allows it.
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 6 * NSEC_PER_SEC), dispatch_get_main_queue(), ^{
        if (mine == probe && !refused) { nw_browser_cancel(mine); probe = nil; }
    });
}

// Looking for a box whose address changed

#pragma clang diagnostic push
#pragma clang diagnostic ignored "-Wdeprecated-declarations"
@interface Finder : NSObject <NSNetServiceBrowserDelegate, NSNetServiceDelegate>
@end
@implementation Finder { NSNetServiceBrowser *_browser; NSMutableArray<NSNetService *> *_seen; }
- (void)look {
    [_browser stop];
    _seen = [NSMutableArray array];
    _browser = [NSNetServiceBrowser new];
    _browser.delegate = self;
    [_browser searchForServicesOfType:@"_iptvbox._tcp." inDomain:@"local."];
    NSNetServiceBrowser *mine = _browser;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 6 * NSEC_PER_SEC), dispatch_get_main_queue(), ^{ [mine stop]; });
}
- (void)netServiceBrowser:(NSNetServiceBrowser *)b didFindService:(NSNetService *)s moreComing:(BOOL)more {
    (void)b; (void)more;
    [_seen addObject:s];
    s.delegate = self;
    [s resolveWithTimeout:5];
}
- (void)netServiceDidResolveAddress:(NSNetService *)s {
    NSData *i = [NSNetService dictionaryFromTXTRecordData:s.TXTRecordData ?: [NSData data]][@"i"];
    NSString *id_ = i ? [[NSString alloc] initWithData:i encoding:NSUTF8StringEncoding] : nil;
    if (!id_) return;
    for (NSData *a in s.addresses) {
        const struct sockaddr_in *in = a.bytes;
        char host[INET_ADDRSTRLEN];
        if (a.length < sizeof *in || in->sin_family != AF_INET || !inet_ntop(AF_INET, &in->sin_addr, host, sizeof host)) continue;
        post_text(APP_LINK_FOUND, [NSString stringWithFormat:@"%@\n%s\n%ld", id_, host, (long)s.port]);
        return;
    }
}
@end
#pragma clang diagnostic pop

void app_link(uint32_t op, uint32_t gen, const uint8_t *data, size_t n) {
    if (app_instead && (op == APP_LINK_KEEP_HOUSE || op == APP_LINK_DIAL)) return; // a measurement leaves no trace in what the person watched, and never plays on the box
    NSData *body = [NSData dataWithBytes:data length:n];
    dispatch_async(dispatch_get_main_queue(), ^{
        if (op == APP_LINK_KEEP) { vault_put(body); return; }
        if (op == APP_LINK_KEEP_HOUSE) { house_put(body); return; }
        if (op == APP_LINK_LISTS) { start_ticks(); lists_order(gen, body); return; }
        if (op == APP_LINK_FORGET) { vault_put(nil); return; }
        if (op == APP_LINK_BARS) { bars_show(body); return; }
        if (op == APP_LINK_PLAYER) { start_ticks(); own_order(gen, body); return; }
        if (op == APP_LINK_SPEAK) { words_speak([[NSString alloc] initWithData:body encoding:NSUTF8StringEncoding]); return; }
        if (op == APP_LINK_BACKUP && gen == 2) { file_read(); return; }
        if (op == APP_LINK_BACKUP) {
            const NSRange end = [body rangeOfData:[NSData dataWithBytes:"\n" length:1] options:0 range:NSMakeRange(0, body.length)];
            if (end.location == NSNotFound) return;
            file_save([[NSString alloc] initWithData:[body subdataWithRange:NSMakeRange(0, end.location)] encoding:NSUTF8StringEncoding], [body subdataWithRange:NSMakeRange(NSMaxRange(end), body.length - NSMaxRange(end))]);
            return;
        }
        if (op == APP_LINK_SHARE) { share_text([[NSString alloc] initWithData:body encoding:NSUTF8StringEncoding]); return; }
        if (op == APP_LINK_LATER) { start_ticks(); dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)gen * (int64_t)NSEC_PER_MSEC), dispatch_get_main_queue(), ^{ post(APP_LINK_TICK, 0, nil); }); return; }
        if (op == APP_LINK_NOW) { // one of the two controls at a time
            NSData *none = [NSData dataWithBytes:"none" length:4];
            lock_show(gen ? none : body);
            here_show(gen ? body : none);
            return;
        }
        if (op == APP_LINK_SLIDE) { slide_order(gen, body); return; }
        if (op >= APP_LINK_CAST_DIAL && op <= APP_LINK_CAST_FIND) { start_ticks(); cast_order(op, gen, body); return; }
        if (op == APP_LINK_BROWSE) {
            static Finder *finder;
            if (!finder) finder = [Finder new];
            [finder look];
            ask_network();
        } else if (op == APP_LINK_DIAL) {
            NSArray<NSString *> *f = [[[NSString alloc] initWithData:body encoding:NSUTF8StringEncoding] componentsSeparatedByString:@"\n"];
            if (f.count == 3) dial(gen, f[0], f[1], f[2]);
        } else if (gen != connection_gen || !connection) {
            return;
        } else if (op == APP_LINK_HANG_UP) { hang_up(); }
        else if (op == APP_LINK_SEND) {
            dispatch_data_t d = dispatch_data_create(body.bytes, body.length, nil, DISPATCH_DATA_DESTRUCTOR_DEFAULT);
            // A failed send ends the connection, which `hear` tells.
            nw_connection_send(connection, d, NW_CONNECTION_DEFAULT_MESSAGE_CONTEXT, true, ^(nw_error_t e) { (void)e; });
        }
    });
}

void link_own(uint32_t turn, NSData *json) { post(APP_LINK_OWN, turn, json); }
void link_list(NSString *text) { post_text(APP_LINK_LIST, text); }
void link_press(NSString *what) { post_text(APP_LINK_PRESS, what); }
void link_file(NSString *what) { post_text(APP_LINK_FILE, what); }
NSString *file_told(NSData *d) {
    if (d.length > 4 << 20) return @"big";
    NSString *text = d ? [[NSString alloc] initWithData:d encoding:NSUTF8StringEncoding] : nil;
    return text ? [@"text\n" stringByAppendingString:text] : @"big";
}

static void send_code(uint8_t kind, NSString *code) {
    if ([code rangeOfString:@"\n"].location != NSNotFound) code = @"";
    post_text(kind, [NSString stringWithFormat:@"%@\n%@", code, stage_name()]);
}

/// Without a box or a stream nothing ticks; the programmes on the screen still have to move on.
static void each_minute(void) {
    const NSTimeInterval now = NSDate.date.timeIntervalSince1970;
    dispatch_after(dispatch_walltime(NULL, (int64_t)((60.05 - fmod(now, 60)) * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{
        if (!ticker) post(APP_LINK_TICK, 0, nil);
        each_minute();
    });
}

void link_code(NSString *code) { send_code(APP_LINK_CODE, code); }
void link_ask(NSString *code) { send_code(APP_LINK_ASK, code); }

void link_no_camera(void) { post(APP_LINK_NO_CAMERA, 0, nil); }

void start_link(void (^to)(int code, NSData *data)) {
    deliver = to;
    cast_start(^(uint8_t kind, uint32_t number, NSData *body) { post(kind, number, body); });
    NSMutableData *house = [time_of_day() mutableCopy];
    [house appendData:[[NSString stringWithFormat:@" %@\n", words_device()] dataUsingEncoding:NSUTF8StringEncoding]];
    [house appendData:[NSData dataWithContentsOfURL:house_file()] ?: NSData.data];
    post(APP_LINK_HOUSE, 0, house);
    NSData *box = vault_get();
    if (box) vault_move();
    post(APP_LINK_OPEN, 0, box); // empty: there is no box
    each_minute();
    stage_sleeps(^{ post(APP_LINK_SLEEP, 0, nil); }, ^{ post(APP_LINK_WAKE, 0, time_of_day()); });
}
