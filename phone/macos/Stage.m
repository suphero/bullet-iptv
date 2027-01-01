#import "Stage.h"
#import <IOKit/pwr_mgt/IOPMLib.h>

@implementation VideoView
- (CALayer *)makeBackingLayer { return [VideoLayer layer]; }
- (CAMetalLayer *)metal { return (CAMetalLayer *)self.layer; }
- (void)show:(BOOL)shown { self.hidden = !shown; }
- (void)fit {
    if (self.window && self.bounds.size.width >= 1 && [(VideoLayer *)self.layer take:self.bounds.size scale:self.window.backingScaleFactor] && self.resized) self.resized();
}
- (void)setFrameSize:(NSSize)s { [super setFrameSize:s]; [self fit]; }
- (void)viewDidChangeBackingProperties { [super viewDidChangeBackingProperties]; [self fit]; }
- (void)viewDidMoveToWindow { [super viewDidMoveToWindow]; [self fit]; }
@end

VideoView *stage_view(NSView *under) {
    VideoView *v = [[VideoView alloc] initWithFrame:under.bounds];
    v.autoresizingMask = NSViewWidthSizable | NSViewHeightSizable;
    v.wantsLayer = YES;
    v.layerContentsRedrawPolicy = NSViewLayerContentsRedrawNever;
    v.layer.backgroundColor = CGColorGetConstantColor(kCGColorBlack);
    v.layerContentsPlacement = NSViewLayerContentsPlacementScaleProportionallyToFit; // while the window grows
    v.metal.framebufferOnly = YES;
    [under addSubview:v];
    [v fit];
    return v;
}
// `under` counts from the top, as Blood's page does.
CGRect stage_place(VideoView *v, BOOL full, CGRect part) {
    const CGRect to = full ? v.superview.bounds : part;
    v.autoresizingMask = full ? NSViewWidthSizable | NSViewHeightSizable : NSViewNotSizable;
    v.frame = to;
    stage_alone(v, full);
    return to;
}
static BOOL alone_now;
BOOL stage_is_alone(void) { return alone_now; }
void stage_alone(VideoView *v, BOOL alone) {
    (void)v;
    alone_now = alone;
    // The pointer goes away with the controls (CONTROLS_MS in own.blood) and comes back when it is moved.
    static NSTimer *watch;
    if (!alone) { [watch invalidate]; watch = nil; return; }
    if (watch) return;
    static NSPoint was; static NSTimeInterval since;
    since = NSProcessInfo.processInfo.systemUptime;
    watch = [NSTimer scheduledTimerWithTimeInterval:0.5 repeats:YES block:^(NSTimer *t) {
        (void)t;
        const NSPoint p = NSEvent.mouseLocation;
        const NSTimeInterval now = NSProcessInfo.processInfo.systemUptime;
        if (!NSEqualPoints(p, was)) { was = p; since = now; }
        else if (now - since > 3.5 && v.window.isKeyWindow && NSPointInRect(p, v.window.frame)) [NSCursor setHiddenUntilMouseMoves:YES];
    }];
}
void stage_sound(BOOL on) { (void)on; }
void stage_awake(BOOL on) {
    static IOPMAssertionID held;
    if (on == (held != 0)) return;
    if (!on) { IOPMAssertionRelease(held); held = 0; }
    else if (IOPMAssertionCreateWithName(kIOPMAssertionTypePreventUserIdleDisplaySleep, kIOPMAssertionLevelOn, CFSTR("Bullet IPTV: film"), &held) != kIOReturnSuccess) held = 0;
}
void stage_watch(void (^left)(void (^)(void)), void (^back)(void), void (^quiet)(void)) {
    (void)quiet;
    NSNotificationCenter *nc = NSWorkspace.sharedWorkspace.notificationCenter;
    [nc addObserverForName:NSWorkspaceWillSleepNotification object:nil queue:nil usingBlock:^(NSNotification *n) {
        (void)n;
        __block BOOL gone = NO;
        left(^{ gone = YES; });
        // The Mac waits with sleeping until this returns.
        NSDate *end = [NSDate dateWithTimeIntervalSinceNow:3];
        while (!gone && end.timeIntervalSinceNow > 0) [NSRunLoop.currentRunLoop runMode:NSDefaultRunLoopMode beforeDate:[NSDate dateWithTimeIntervalSinceNow:0.05]];
    }];
    [nc addObserverForName:NSWorkspaceDidWakeNotification object:nil queue:nil usingBlock:^(NSNotification *n) { (void)n; back(); }];
}
BOOL stage_behind(BOOL on) { (void)on; return NO; } // a Mac that sleeps plays nothing, and one that does not is never behind
void stage_hold(double seconds) { (void)seconds; }
/// Between the first byte for a Chromecast and the word that the provider was let go.
static BOOL feeding;
void stage_feed(BOOL on) {
    feeding = on;
    static IOPMAssertionID held;
    static uint32_t asked;
    const uint32_t mine = ++asked;
    if (on) {
        if (!held && IOPMAssertionCreateWithName(kIOPMAssertionTypePreventUserIdleSystemSleep, kIOPMAssertionLevelOn, CFSTR("Bullet IPTV: Chromecast"), &held) != kIOReturnSuccess) held = 0;
        return;
    }
    // The next episode may follow at once.
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 5 * NSEC_PER_SEC), dispatch_get_main_queue(), ^{
        if (mine != asked || !held) return;
        IOPMAssertionRelease(held);
        held = 0;
    });
}
void stage_feed_for(double seconds) { (void)seconds; } // a Mac that sleeps gives the TV back
NSString *stage_name(void) { return NSHost.currentHost.localizedName ?: @"Mac"; }
void stage_sleeps(void (^asleep)(void), void (^awakes)(void)) {
    NSNotificationCenter *nc = NSWorkspace.sharedWorkspace.notificationCenter;
    [nc addObserverForName:NSWorkspaceWillSleepNotification object:nil queue:nil usingBlock:^(NSNotification *x) {
        (void)x;
        asleep(); // ends a cast; the Mac waits with sleeping until this returns
        NSDate *end = [NSDate dateWithTimeIntervalSinceNow:3];
        while (feeding && end.timeIntervalSinceNow > 0) [NSRunLoop.currentRunLoop runMode:NSDefaultRunLoopMode beforeDate:[NSDate dateWithTimeIntervalSinceNow:0.05]];
    }];
    [nc addObserverForName:NSWorkspaceDidWakeNotification object:nil queue:nil usingBlock:^(NSNotification *x) { (void)x; awakes(); }];
}
