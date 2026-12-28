#import "Samsung.h"
#include <arpa/inet.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <unistd.h>

static void (^on_up)(uint32_t);
static void (^on_said)(uint32_t, NSString *, NSString *);
static void (^on_down)(uint32_t);
static uint32_t now_gen;
static NSDictionary<NSString *, NSURL *> *doors; // service -> where it is asked
static NSMutableArray<void (^)(void)> *waiting;
static bool busy;

static NSURLSession *session(void) {
    static NSURLSession *s;
    if (!s) {
        NSURLSessionConfiguration *c = NSURLSessionConfiguration.ephemeralSessionConfiguration;
        c.timeoutIntervalForRequest = 8;
        c.allowsCellularAccess = NO;
        s = [NSURLSession sessionWithConfiguration:c];
    }
    return s;
}

static NSString *between(NSString *t, NSString *from, NSString *to) {
    const NSRange a = [t rangeOfString:from];
    if (a.location == NSNotFound) return nil;
    const NSUInteger start = NSMaxRange(a);
    const NSRange b = [t rangeOfString:to options:0 range:NSMakeRange(start, t.length - start)];
    return b.location == NSNotFound ? nil : [t substringWithRange:NSMakeRange(start, b.location - start)];
}

/// Asks the TV itself where its description is. The usual question to the whole network needs a permission from Apple.
static NSURL *where_is_it(NSString *host) {
    struct sockaddr_in to = {.sin_family = AF_INET, .sin_port = htons(1900)};
    if (inet_pton(AF_INET, host.UTF8String, &to.sin_addr) != 1) return nil;
    const int s = socket(AF_INET, SOCK_DGRAM, 0);
    if (s < 0) return nil;
    const struct timeval t = {.tv_sec = 1, .tv_usec = 500000};
    setsockopt(s, SOL_SOCKET, SO_RCVTIMEO, &t, sizeof t);
    NSString *ask = [NSString stringWithFormat:@"M-SEARCH * HTTP/1.1\r\nHOST: %@:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 1\r\nST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n", host];
    NSURL *found = nil;
    for (int i = 0; i < 3 && !found; i++) {
        char b[2048];
        struct sockaddr_in from = {0};
        socklen_t l = sizeof from;
        sendto(s, ask.UTF8String, strlen(ask.UTF8String), 0, (struct sockaddr *)&to, sizeof to);
        const ssize_t n = recvfrom(s, b, sizeof b, 0, (struct sockaddr *)&from, &l);
        if (n <= 0 || from.sin_addr.s_addr != to.sin_addr.s_addr) continue; // it answers from another port than it was asked at
        NSString *a = [[NSString alloc] initWithBytes:b length:(NSUInteger)n encoding:NSISOLatin1StringEncoding];
        for (NSString *line in [a componentsSeparatedByString:@"\r\n"]) {
            if (![line.lowercaseString hasPrefix:@"location:"]) continue;
            NSURL *u = [NSURL URLWithString:[[line substringFromIndex:9] stringByTrimmingCharactersInSet:NSCharacterSet.whitespaceCharacterSet]];
            if ([u.host isEqual:host]) found = u;
        }
    }
    close(s);
    return found;
}

static void next(void) {
    if (busy || !waiting.count) return;
    void (^go)(void) = waiting.firstObject;
    [waiting removeObjectAtIndex:0];
    busy = true;
    go();
}

static void gone(uint32_t gen) {
    if (gen != now_gen) return;
    now_gen = 0;
    [waiting removeAllObjects];
    on_down(gen);
}

void samsung_start(void (^up)(uint32_t), void (^said)(uint32_t, NSString *, NSString *), void (^down)(uint32_t)) {
    on_up = up;
    on_said = said;
    on_down = down;
    waiting = [NSMutableArray array];
}

void samsung_dial(uint32_t gen, NSString *host) {
    now_gen = gen;
    dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
        NSURL *about = where_is_it(host);
        if (!about) { dispatch_async(dispatch_get_main_queue(), ^{ gone(gen); }); return; }
        [[session() dataTaskWithURL:about completionHandler:^(NSData *d, NSURLResponse *r, NSError *e) {
            (void)r; (void)e;
            NSString *t = d ? [[NSString alloc] initWithData:d encoding:NSUTF8StringEncoding] : nil;
            NSMutableDictionary<NSString *, NSURL *> *all = [NSMutableDictionary dictionary];
            for (NSString *part in [t componentsSeparatedByString:@"<service>"]) {
                for (NSString *name in @[@"AVTransport", @"RenderingControl"]) {
                    if (![between(part, @"<serviceType>", @"</serviceType>") containsString:[NSString stringWithFormat:@":%@:", name]]) continue;
                    NSURL *u = [NSURL URLWithString:between(part, @"<controlURL>", @"</controlURL>") ?: @"" relativeToURL:about].absoluteURL;
                    if ([u.host isEqual:host]) all[name] = u;
                }
            }
            dispatch_async(dispatch_get_main_queue(), ^{
                if (gen != now_gen) return;
                if (all.count < 2) { gone(gen); return; }
                doors = all;
                on_up(gen);
            });
        }] resume];
    });
}

void samsung_ask(uint32_t gen, NSString *service, NSString *what, NSString *rest) {
    NSURL *door = doors[service];
    if (gen != now_gen || !door) return;
    NSString *kind = [NSString stringWithFormat:@"urn:schemas-upnp-org:service:%@:1", service];
    NSMutableURLRequest *q = [NSMutableURLRequest requestWithURL:door];
    q.HTTPMethod = @"POST";
    [q setValue:@"text/xml; charset=\"utf-8\"" forHTTPHeaderField:@"Content-Type"];
    [q setValue:[NSString stringWithFormat:@"\"%@#%@\"", kind, what] forHTTPHeaderField:@"SOAPACTION"];
    q.HTTPBody = [[NSString stringWithFormat:@"<?xml version=\"1.0\" encoding=\"utf-8\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:%@ xmlns:u=\"%@\">%@</u:%@></s:Body></s:Envelope>", what, kind, rest, what] dataUsingEncoding:NSUTF8StringEncoding];
    [waiting addObject:^{
        [[session() dataTaskWithRequest:q completionHandler:^(NSData *d, NSURLResponse *r, NSError *e) {
            NSString *t = d ? [[NSString alloc] initWithData:d encoding:NSUTF8StringEncoding] ?: @"" : @"";
            const long code = [r isKindOfClass:NSHTTPURLResponse.class] ? (long)((NSHTTPURLResponse *)r).statusCode : 0;
            dispatch_async(dispatch_get_main_queue(), ^{
                busy = false;
                if (gen == now_gen) {
                    if (e || !code) gone(gen);
                    else on_said(gen, what, code == 200 ? t : [@"error " stringByAppendingString:between(t, @"<errorCode>", @"</errorCode>") ?: @"0"]);
                }
                next();
            });
        }] resume];
    }];
    next();
}

void samsung_hang_up(uint32_t gen) { if (gen == now_gen) now_gen = 0; }
