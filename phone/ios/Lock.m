#import "Lock.h"
#import "BoxLink.h"
#import "Lists.h"
#import "Iptv-Swift.h"
#import <Network/Network.h>

extern uint64_t app_lock_command(const uint8_t *m, size_t ml, const uint8_t *w, size_t wl, const uint8_t *k, size_t kl, uint8_t *out, size_t cap);
extern uint64_t app_lock_news(const uint8_t *m, size_t ml, uint8_t *out, size_t cap);
NSData *vault_get(void);

void lock_show(NSData *news) {
    NSArray<NSString *> *f = [[[NSString alloc] initWithData:news encoding:NSUTF8StringEncoding] componentsSeparatedByString:@"\n"];
    if (f.count == 8) [LockActivity showWithLive:[f[1] isEqualToString:@"1"] key:f[7] title:f[5] sub:f[6]];
    else [LockActivity end];
}

/// One press: greet, read what plays, send the command that fits, wait for its answer.
@interface Press : NSObject
@property(nonatomic) nw_connection_t line;
@property(nonatomic) NSMutableData *inbox;
@property(nonatomic) NSData *what, *key;
@property(nonatomic) NSString *news;
@property(nonatomic, copy) void (^done)(NSString *);
@end

@implementation Press
- (void)finish:(NSString *)news {
    if (!_done) return;
    void (^d)(NSString *) = _done;
    _done = nil;
    if (_line) nw_connection_cancel(_line);
    _line = nil;
    d(news);
}
- (void)send:(NSData *)body {
    const uint32_t n = htonl((uint32_t)body.length);
    NSMutableData *all = [NSMutableData dataWithBytes:&n length:4];
    [all appendData:body];
    dispatch_data_t d = dispatch_data_create(all.bytes, all.length, nil, DISPATCH_DATA_DESTRUCTOR_DEFAULT);
    nw_connection_send(_line, d, NW_CONNECTION_DEFAULT_MESSAGE_CONTEXT, true, ^(nw_error_t e) { (void)e; });
}
- (void)message:(NSData *)body {
    NSDictionary *m = [NSJSONSerialization JSONObjectWithData:body options:0 error:nil];
    if (![m isKindOfClass:NSDictionary.class]) return;
    NSString *t = m[@"t"];
    if ([t isEqual:@"state"] && !_news) {
        uint8_t out[4096];
        const uint64_t n = app_lock_news(body.bytes, body.length, out, sizeof out);
        _news = [[NSString alloc] initWithBytes:out length:n encoding:NSUTF8StringEncoding] ?: @"none";
        const uint64_t c = app_lock_command(body.bytes, body.length, _what.bytes, _what.length, _key.bytes, _key.length, out, sizeof out);
        if (c) [self send:[NSData dataWithBytes:out length:c]];
        else [self finish:_news];
    } else if (([t isEqual:@"ok"] || [t isEqual:@"error"]) && [m[@"n"] isEqual:@1]) {
        const BOOL stopped = [t isEqual:@"ok"] && [_what isEqualToData:[@"stop" dataUsingEncoding:NSUTF8StringEncoding]];
        [self finish:stopped ? @"none" : _news];
    } else if ([t isEqual:@"no"]) { [self finish:nil]; }
}
- (void)hear {
    nw_connection_t c = _line;
    if (!c) return;
    nw_connection_receive(c, 1, 1 << 16, ^(dispatch_data_t content, nw_content_context_t x, bool complete, nw_error_t error) {
        (void)x;
        if (c != self.line) return;
        if (content) [self.inbox appendData:(NSData *)content];
        while (self.done && self.inbox.length >= 4) {
            uint32_t n;
            [self.inbox getBytes:&n length:4];
            n = ntohl(n);
            if (n > 1 << 22) { [self finish:nil]; return; }
            if (self.inbox.length < 4 + (NSUInteger)n) break;
            NSData *one = [self.inbox subdataWithRange:NSMakeRange(4, n)];
            [self.inbox replaceBytesInRange:NSMakeRange(0, 4 + n) withBytes:NULL length:0];
            [self message:one];
        }
        if (error || complete) { [self finish:nil]; return; }
        [self hear];
    });
}
@end

void lock_press(NSString *what, NSString *key, void (^done)(NSString *)) {
    NSData *box = vault_get();
    NSArray<NSString *> *f = box ? [[[NSString alloc] initWithData:box encoding:NSUTF8StringEncoding] componentsSeparatedByString:@"\n"] : nil;
    if (f.count != 5) { done(nil); return; }
    Press *p = [Press new];
    p.inbox = [NSMutableData data];
    p.what = [what dataUsingEncoding:NSUTF8StringEncoding];
    p.key = [key dataUsingEncoding:NSUTF8StringEncoding];
    p.done = done;
    p.line = nw_connection_create(nw_endpoint_create_host(f[0].UTF8String, f[1].UTF8String), link_parameters(f[2]));
    nw_connection_set_queue(p.line, dispatch_get_main_queue());
    nw_connection_t c = p.line;
    nw_connection_set_state_changed_handler(c, ^(nw_connection_state_t state, nw_error_t e) {
        (void)e;
        if (c != p.line) return;
        if (state == nw_connection_state_ready) {
            [p send:[NSJSONSerialization dataWithJSONObject:@{ @"t": @"hello", @"token": f[4] } options:0 error:nil]];
            [p hear];
        } else if (state == nw_connection_state_failed) { [p finish:nil]; }
    });
    nw_connection_start(c);
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 5 * NSEC_PER_SEC), dispatch_get_main_queue(), ^{ [p finish:nil]; });
}
