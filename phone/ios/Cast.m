#import "Cast.h"
#import <Network/Network.h>
#import "Stage.h"
#include <arpa/inet.h>
#include "castwire.h"
#include "desk.h"
#include "shell.h"

static void (^tell)(uint8_t kind, uint32_t number, NSData *body);
static NSMutableDictionary<NSString *, NSString *> *hosts; // id -> "address\nport"
static nw_connection_t line;
static uint32_t line_gen, waiting_gen;
static NSString *line_id, *waiting_id;
static NSMutableData *inbox;

static void tell_text(uint8_t kind, uint32_t number, NSString *text) { tell(kind, number, [text dataUsingEncoding:NSUTF8StringEncoding]); }

static void desk_told(uint32_t turn, const char *text) {
    NSString *t = @(text);
    dispatch_async(dispatch_get_main_queue(), ^{
        if ([t hasPrefix:@"broke"] || [t hasPrefix:@"dropped"]) stage_feed(NO); // "from" is no end
        tell_text(APP_LINK_SERVED, turn, t);
    });
}

// The line

static void hang_up(void) {
    if (line) nw_connection_cancel(line);
    line = nil;
    inbox = nil;
}

static void broken(nw_connection_t c, uint32_t gen) {
    if (c != line) return;
    hang_up();
    if (line_id) [hosts removeObjectForKey:line_id]; // it may have another address by now
    tell(APP_LINK_CAST_DOWN, gen, nil);
}

static void hear(nw_connection_t c, uint32_t gen) {
    nw_connection_receive(c, 1, 1 << 16, ^(dispatch_data_t content, nw_content_context_t context, bool complete, nw_error_t error) {
        (void)context;
        if (c != line) return;
        if (content) [inbox appendData:(NSData *)content];
        for (;;) {
            struct cast_msg m;
            size_t used = 0;
            const int r = cast_unpack(inbox.bytes, inbox.length, &m, &used);
            if (r < 0) { broken(c, gen); return; }
            if (!r) break;
            NSMutableData *d = [NSMutableData dataWithBytes:m.ns length:m.ns_len];
            [d appendBytes:"\n" length:1];
            [d appendBytes:m.body length:m.body_len];
            tell(APP_LINK_CAST_SAID, gen, d);
            [inbox replaceBytesInRange:NSMakeRange(0, used) withBytes:NULL length:0];
        }
        if (error || complete) { broken(c, gen); return; }
        hear(c, gen);
    });
}

static void dial(uint32_t gen, NSString *id_) {
    hang_up();
    NSArray<NSString *> *at = [hosts[id_] componentsSeparatedByString:@"\n"];
    // A Chromecast signs its own certificate, and there is nothing to know it by.
    nw_parameters_t how = nw_parameters_create_secure_tcp(^(nw_protocol_options_t tls) {
        sec_protocol_options_t sec = nw_tls_copy_sec_protocol_options(tls);
        sec_protocol_options_set_verify_block(sec, ^(sec_protocol_metadata_t m, sec_trust_t t, sec_protocol_verify_complete_t done) { (void)m; (void)t; done(true); }, dispatch_get_main_queue());
    }, ^(nw_protocol_options_t tcp) { nw_tcp_options_set_no_delay(tcp, true); });
    nw_connection_t c = nw_connection_create(nw_endpoint_create_host(at[0].UTF8String, at[1].UTF8String), how);
    line = c;
    line_gen = gen;
    line_id = id_;
    inbox = [NSMutableData data];
    desk_guest(at[0].UTF8String);
    nw_connection_set_queue(c, dispatch_get_main_queue());
    nw_connection_set_state_changed_handler(c, ^(nw_connection_state_t state, nw_error_t error) {
        if (c != line) return;
        if (state == nw_connection_state_ready) { tell(APP_LINK_CAST_UP, gen, nil); hear(c, gen); }
        else if (state == nw_connection_state_failed || (state == nw_connection_state_waiting && error)) broken(c, gen);
    });
    nw_connection_start(c);
}

static void say_to_it(uint32_t gen, NSData *body) {
    if (!line || gen != line_gen) return;
    NSArray<NSString *> *f = [[[NSString alloc] initWithData:body encoding:NSUTF8StringEncoding] componentsSeparatedByString:@"\n"];
    if (f.count < 3) return;
    NSString *json = [[f subarrayWithRange:NSMakeRange(2, f.count - 2)] componentsJoinedByString:@"\n"];
    NSMutableData *d = [NSMutableData dataWithLength:body.length + 256];
    const size_t n = cast_pack(f[1].UTF8String, f[0].UTF8String, json.UTF8String, d.mutableBytes, d.length);
    if (!n) return;
    dispatch_data_t out = dispatch_data_create(d.bytes, n, nil, DISPATCH_DATA_DESTRUCTOR_DEFAULT);
    nw_connection_send(line, out, NW_CONNECTION_DEFAULT_MESSAGE_CONTEXT, true, ^(nw_error_t e) { (void)e; });
}

// Finding them

#pragma clang diagnostic push
#pragma clang diagnostic ignored "-Wdeprecated-declarations"
@interface CastFinder : NSObject <NSNetServiceBrowserDelegate, NSNetServiceDelegate>
@end
@implementation CastFinder { NSNetServiceBrowser *_browser; NSMutableArray<NSNetService *> *_seen; }
- (void)look {
    [_browser stop];
    _seen = [NSMutableArray array];
    _browser = [NSNetServiceBrowser new];
    _browser.delegate = self;
    [_browser searchForServicesOfType:@"_googlecast._tcp." inDomain:@"local."];
    NSNetServiceBrowser *mine = _browser;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 8 * NSEC_PER_SEC), dispatch_get_main_queue(), ^{ [mine stop]; });
}
- (void)netServiceBrowser:(NSNetServiceBrowser *)b didFindService:(NSNetService *)s moreComing:(BOOL)more {
    (void)b; (void)more;
    [_seen addObject:s];
    s.delegate = self;
    [s resolveWithTimeout:5];
}
- (void)netServiceDidResolveAddress:(NSNetService *)s {
    NSDictionary<NSString *, NSData *> *txt = [NSNetService dictionaryFromTXTRecordData:s.TXTRecordData ?: [NSData data]];
    NSString *(^word)(NSString *) = ^NSString *(NSString *k) { return txt[k] ? [[NSString alloc] initWithData:txt[k] encoding:NSUTF8StringEncoding] : nil; };
    NSString *id_ = word(@"id"), *name = [word(@"fn") ?: @"Chromecast" stringByReplacingOccurrencesOfString:@"\n" withString:@" "];
    // The first bit says that it has a picture; a loudspeaker has none.
    if (!id_.length || !(word(@"ca").integerValue & 1)) return;
    for (NSData *a in s.addresses) {
        const struct sockaddr_in *in = a.bytes;
        char host[INET_ADDRSTRLEN];
        if (a.length < sizeof *in || in->sin_family != AF_INET || !inet_ntop(AF_INET, &in->sin_addr, host, sizeof host)) continue;
        hosts[id_] = [NSString stringWithFormat:@"%s\n%ld", host, (long)s.port];
        tell_text(APP_LINK_CAST_FOUND, 0, [NSString stringWithFormat:@"%@\n%@\n%s", id_, name, host]);
        if ([waiting_id isEqual:id_]) { waiting_id = nil; dial(waiting_gen, id_); }
        return;
    }
}
@end
#pragma clang diagnostic pop

static void look(void) {
    static CastFinder *finder;
    if (!finder) finder = [CastFinder new];
    [finder look];
}

void cast_start(void (^post)(uint8_t, uint32_t, NSData *)) {
    tell = post;
    hosts = [NSMutableDictionary dictionary];
    desk_open(desk_told);
}

void cast_order(uint32_t op, uint32_t number, NSData *body) {
    NSString *id_ = op == APP_LINK_CAST_DIAL ? [[NSString alloc] initWithData:body encoding:NSUTF8StringEncoding] : nil;
    if (op == APP_LINK_CAST_FIND) look();
    else if (op == APP_LINK_CAST_SEND) say_to_it(number, body);
    else if (op == APP_LINK_CAST_HANG_UP) {
        waiting_id = nil;
        // What was just said, a stop, still has to leave.
        nw_connection_t c = line;
        if (c && number == line_gen) { line = nil; inbox = nil; nw_connection_send(c, nil, NW_CONNECTION_FINAL_MESSAGE_CONTEXT, true, ^(nw_error_t e) { (void)e; nw_connection_cancel(c); }); }
    } else if (op == APP_LINK_CAST_DIAL && id_) {
        desk_guest(""); // the film that is ordered next waits for the new address
        if (hosts[id_]) { dial(number, id_); return; }
        waiting_id = id_;
        waiting_gen = number;
        look();
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 9 * NSEC_PER_SEC), dispatch_get_main_queue(), ^{
            if (waiting_id && waiting_gen == number) { waiting_id = nil; tell(APP_LINK_CAST_DOWN, number, nil); }
        });
    } else if (op == APP_LINK_SERVE) {
        if (body.length > 5) stage_feed(YES);
        desk_order(number, body.bytes, body.length);
    }
}
