#import "Keeper.h"
#import "Lists.h"
#import <QuartzCore/QuartzCore.h>
#include <stdatomic.h>
#include <sys/sysctl.h>
#include <sys/time.h>
#include "list_store.h"
#include "shell.h"

/// A folder of the app's own. On the Mac the system's folders belong to all apps.
static NSString *own_dir(NSSearchPathDirectory which) {
    NSString *dir = NSSearchPathForDirectoriesInDomains(which, NSUserDomainMask, YES).firstObject;
#if TARGET_OS_OSX
    // The app had another name before: what it kept comes along.
    NSString *before = [dir stringByAppendingPathComponent:@"ZIPTV"];
    dir = [dir stringByAppendingPathComponent:@"Bullet IPTV"];
    if (![NSFileManager.defaultManager fileExistsAtPath:dir]) [NSFileManager.defaultManager moveItemAtPath:before toPath:dir error:nil];
    [NSFileManager.defaultManager createDirectoryAtPath:dir withIntermediateDirectories:YES attributes:nil error:nil];
#endif
    return dir;
}
NSString *keeper_caches(void) { return own_dir(NSCachesDirectory); }
NSString *keeper_support(void) { return own_dir(NSApplicationSupportDirectory); }
NSString *keeper_vault(NSString *what) {
    NSString *owner = @"ev.iptv.app";
#if TARGET_OS_OSX
    // Two apps on one Mac see the same keychain: the store's keeps its secrets apart from those of the one built here.
    NSString *id = NSBundle.mainBundle.bundleIdentifier;
    if (![id isEqual:@"ev.iptv.mac"]) owner = id;
#endif
    return [NSString stringWithFormat:@"%@.%@", owner, what];
}

/// Numbers only: never a name or an address.
void app_note(const uint8_t *line, size_t n) {
    static NSFileHandle *log;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        NSString *path = [keeper_caches() stringByAppendingPathComponent:@"app.log"];
        [NSFileManager.defaultManager createFileAtPath:path contents:nil attributes:nil];
        log = [NSFileHandle fileHandleForWritingAtPath:path];
    });
    @synchronized(log) {
        [log writeData:[NSData dataWithBytes:line length:n]];
        [log writeData:[NSData dataWithBytes:"\n" length:1]];
#if TARGET_OS_OSX && !defined APP_STORE
        fprintf(stderr, "%.*s\n", (int)n, line); // nobody but the app may read a sandboxed one's folder
#endif
    }
}
void note(NSString *line) { app_note((const uint8_t *)line.UTF8String, strlen(line.UTF8String)); }

static void (^say)(int code, NSData *data);

/// The list store has one owner: everything it does happens here, one after another.
static dispatch_queue_t store(void) {
    static dispatch_queue_t q;
    static dispatch_once_t once;
    dispatch_once(&once, ^{ q = dispatch_queue_create("list", dispatch_queue_attr_make_with_qos_class(DISPATCH_QUEUE_SERIAL, QOS_CLASS_USER_INITIATED, 0)); });
    return q;
}
/// Which list is open, by the number of its place: 0 is the box's, 1 the first of this device. Written only by the store's queue.
static _Atomic uint32_t open_place = 1;
/// Where the next file goes that a person gives, and where the one goes that waits for an answer.
static _Atomic int64_t next_place = -1;
static uint32_t asked_place = 1;
uint32_t keeper_place(void) { return open_place; }
NSString *keeper_named(NSString *name, uint32_t place) { return place == 1 ? name : [NSString stringWithFormat:@"%@-%u", name, place]; }
static NSString *place_file(void) { return [keeper_support() stringByAppendingPathComponent:@"place"]; }
static NSString *list_dir(uint32_t place) {
    NSString *dir = [keeper_support() stringByAppendingPathComponent:keeper_named(@"list", place)];
    [NSFileManager.defaultManager createDirectoryAtPath:dir withIntermediateDirectories:YES attributes:nil error:nil];
    return dir;
}
static void tell(int code, NSData *data) {
    dispatch_async(dispatch_get_main_queue(), ^{ say(code, data); });
}
static void news(uint32_t verdict, uint64_t before, uint64_t now) {
    NSMutableData *d = [NSMutableData dataWithBytes:&verdict length:4];
    [d appendBytes:&before length:8];
    [d appendBytes:&now length:8];
    tell(APP_LIST_NEWS, d);
}
/// Hands the list in use to the screen. On the store's queue.
static BOOL show_list(void) {
    uint8_t payload[12];
    const BOOL ready = app_list_ready(payload);
    tell(ready ? APP_LIST_READY : APP_LIST_MISSING, ready ? [NSData dataWithBytes:payload length:sizeof payload] : nil);
    if (ready) lists_tell_sha();
    return ready;
}
/// This place is open now: kept for the next start, and the screens hear it before they get the list.
static void opened(uint32_t place) {
    const uint32_t before = open_place;
    open_place = place;
    if (place != before && ![[NSString stringWithFormat:@"%u", place] writeToFile:place_file() atomically:YES encoding:NSUTF8StringEncoding error:nil]) note(@"APP place not kept");
    link_list([NSString stringWithFormat:@"slot\n%u", place]);
    if (place != before) lists_change_guide(before);
}
static void accept_list(uint32_t place) {
    if (list_accept(list_dir(place).fileSystemRepresentation) != LIST_OK) { news(APP_UNREADABLE, 0, 0); return; }
    if (place != open_place) opened(place);
    show_list();
}
/// Judges a file and uses it when it is good; the file is removed. On the store's queue. True when it took its place.
static BOOL take(NSString *file) {
    const int64_t next = atomic_exchange(&next_place, -1);
    const uint32_t place = asked_place = next < 0 ? open_place : (uint32_t)next;
    struct list_offer o = { 0 };
    const enum list_result r = list_offer(list_dir(place).fileSystemRepresentation, file.fileSystemRepresentation, &o);
    [NSFileManager.defaultManager removeItemAtPath:file error:nil];
    note([NSString stringWithFormat:@"APP offer result=%d verdict=%d", r, r == LIST_OK ? (int)o.verdict : -1]);
    if (r != LIST_OK) news(APP_UNREADABLE, 0, 0);
    else if (o.verdict == LIST_TAKE) { accept_list(place); return YES; }
    else news(o.verdict, o.before, o.now);
    return NO;
}

void shell_guide(NSData *small) { tell(APP_GUIDE_READY, small); }

NSString *shell_arrived(NSString *file, int64_t announced, BOOL sure, uint32_t place, NSString *answer) {
    __block NSString *why = @"io";
    dispatch_sync(store(), ^{
        struct list_offer o = { 0 };
        asked_place = place;
        const enum list_result r = list_arrived_with(list_dir(place).fileSystemRepresentation, file.fileSystemRepresentation, announced, answer.fileSystemRepresentation, &o);
        [NSFileManager.defaultManager removeItemAtPath:file error:nil];
        note([NSString stringWithFormat:@"APP arrived result=%d verdict=%d", r, r == LIST_OK ? (int)o.verdict : -1]);
        if (r != LIST_OK) return;
        why = o.verdict == LIST_EMPTY ? @"empty" : o.verdict == LIST_NOT_A_LIST ? @"not_a_list" : o.verdict == LIST_CUT ? @"cut" : o.verdict == LIST_TOO_BIG ? @"too_big" : @"";
        if (o.verdict == LIST_TAKE || (o.verdict == LIST_ASK && sure)) accept_list(place);
        else if (o.verdict == LIST_ASK) news(o.verdict, o.before, o.now);
    });
    return why;
}
void keeper_put_next(uint32_t place) { next_place = place; }
NSString *keeper_use(uint32_t place) {
    __block NSString *why;
    dispatch_sync(store(), ^{
        const enum list_result r = list_use(list_dir(place).fileSystemRepresentation);
        note([NSString stringWithFormat:@"APP place result=%d", r]);
        why = r == LIST_OK ? @"" : r == LIST_NONE ? @"none" : @"io";
        if (r != LIST_OK) return;
        next_place = -1;
        opened(place);
        show_list();
    });
    return why;
}
void keeper_drop(uint32_t place) {
    dispatch_sync(store(), ^{ if (place != open_place) [NSFileManager.defaultManager removeItemAtPath:list_dir(place) error:nil]; });
}
void keeper_take(NSString *file) {
    news(APP_TAKING, 0, 0);
    dispatch_async(store(), ^{ take(file); });
}
void keeper_accept(void) { dispatch_async(store(), ^{ accept_list(asked_place); }); }
void keeper_discard(void) { dispatch_async(store(), ^{ list_discard(list_dir(asked_place).fileSystemRepresentation); }); }

void keeper_open(void (^tell_screen)(int code, NSData *data), void (^done)(void)) {
    say = tell_screen;
    dispatch_async(store(), ^{
        NSString *given = [keeper_caches() stringByAppendingPathComponent:@"list.m3u"];
        const CFTimeInterval t0 = CACurrentMediaTime();
        NSString *kept = [NSString stringWithContentsOfFile:place_file() encoding:NSUTF8StringEncoding error:nil];
        if (kept) open_place = (uint32_t)kept.intValue;
        opened(open_place);
        const enum list_result result = list_open(list_dir(open_place).fileSystemRepresentation);
        const BOOL offered = [NSFileManager.defaultManager fileExistsAtPath:given];
        // The old list first: what is said about the new one comes after it.
        BOOL ready = result == LIST_OK && show_list();
        if (offered) ready = take(given) || ready;
        else if (!ready) show_list();
        lists_show_guide();
        struct kinfo_proc me; size_t size = sizeof me;
        if (!sysctl((int[]){ CTL_KERN, KERN_PROC, KERN_PROC_PID, getpid() }, 4, &me, &size, NULL, 0)) {
            struct timeval now; gettimeofday(&now, NULL);
            const struct timeval began = me.kp_proc.p_starttime;
            note([NSString stringWithFormat:@"APP home since_start_ms=%ld", (now.tv_sec - began.tv_sec) * 1000L + (now.tv_usec - began.tv_usec) / 1000]);
        }
        note([NSString stringWithFormat:@"APP list opened=%d ready=%d ms=%.1f", result, ready, (CACurrentMediaTime() - t0) * 1000]);
        dispatch_async(dispatch_get_main_queue(), done);
    });
}
