#import "Stage.h"
#import "Lock.h"
#import <AVFoundation/AVFoundation.h>
#import "BloodViewController.h"
#include "shell.h"

@implementation VideoView
+ (Class)layerClass { return VideoLayer.class; }
- (CAMetalLayer *)metal { return (CAMetalLayer *)self.layer; }
- (void)show:(BOOL)shown { self.alpha = shown; }
- (void)layoutSubviews {
    [super layoutSubviews];
    if ([(VideoLayer *)self.layer take:self.bounds.size scale:self.window.screen.nativeScale ?: 3] && self.resized) self.resized();
}
@end

static const UIViewAutoresizing ALL = UIViewAutoresizingFlexibleWidth | UIViewAutoresizingFlexibleHeight;

VideoView *stage_view(UIView *under) {
    VideoView *v = [[VideoView alloc] initWithFrame:under.bounds];
    v.autoresizingMask = ALL;
    v.backgroundColor = UIColor.blackColor;
    v.metal.framebufferOnly = YES;
    v.layer.contentsGravity = kCAGravityResizeAspect; // while the screen turns
    [under addSubview:v];
    [v layoutIfNeeded];
    return v;
}
CGRect stage_place(VideoView *v, BOOL full, CGRect part) {
    // Blood's page is as high as the screen and as wide as the safe area.
    UIView *all = v.superview;
    const CGRect to = full ? all.bounds : CGRectMake(part.origin.x * blood_zoom + all.safeAreaInsets.left, part.origin.y * blood_zoom, part.size.width * blood_zoom, part.size.height * blood_zoom);
    v.autoresizingMask = full ? ALL : UIViewAutoresizingNone;
    stage_alone(v, full);
    [UIView animateWithDuration:UIAccessibilityIsReduceMotionEnabled() ? 0 : 0.22 animations:^{ v.frame = to; [v layoutIfNeeded]; }];
    return to;
}
void stage_alone(VideoView *v, BOOL alone) {
    for (UIViewController *c in v.window.rootViewController.childViewControllers)
        if ([c isKindOfClass:BloodViewController.class]) ((BloodViewController *)c).hidesHome = alone;
}
void stage_sound(BOOL on) {
    AVAudioSession *audio = AVAudioSession.sharedInstance;
    if (!on) { [audio setActive:NO withOptions:AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation error:nil]; return; }
    // Set each time: feeding a Chromecast uses the session in another way.
    [audio setCategory:AVAudioSessionCategoryPlayback mode:AVAudioSessionModeMoviePlayback options:0 error:nil];
    [audio setActive:YES error:nil];
}
void stage_awake(BOOL on) { UIApplication.sharedApplication.idleTimerDisabled = on; }

void stage_watch(void (^left)(void (^)(void)), void (^back)(void), void (^quiet)(void)) {
    NSNotificationCenter *nc = NSNotificationCenter.defaultCenter;
    [nc addObserverForName:UIApplicationDidEnterBackgroundNotification object:nil queue:nil usingBlock:^(NSNotification *n) {
        (void)n;
        UIApplication *app = UIApplication.sharedApplication;
        __block UIBackgroundTaskIdentifier time = [app beginBackgroundTaskWithExpirationHandler:^{ [app endBackgroundTask:time]; time = UIBackgroundTaskInvalid; }];
        left(^{
            if (time != UIBackgroundTaskInvalid) [app endBackgroundTask:time];
            time = UIBackgroundTaskInvalid;
        });
    }];
    [nc addObserverForName:UIApplicationWillEnterForegroundNotification object:nil queue:nil usingBlock:^(NSNotification *n) { (void)n; back(); }];
    /// A call: the person starts the film again, not the system.
    [nc addObserverForName:AVAudioSessionInterruptionNotification object:nil queue:NSOperationQueue.mainQueue usingBlock:^(NSNotification *n) {
        if ([n.userInfo[AVAudioSessionInterruptionTypeKey] unsignedIntegerValue] == AVAudioSessionInterruptionTypeBegan) quiet();
    }];
    [nc addObserverForName:AVAudioSessionRouteChangeNotification object:nil queue:NSOperationQueue.mainQueue usingBlock:^(NSNotification *n) {
        if ([n.userInfo[AVAudioSessionRouteChangeReasonKey] unsignedIntegerValue] == AVAudioSessionRouteChangeReasonOldDeviceUnavailable) quiet();
    }];
}

// Staying awake: iOS lets an app run behind a locked screen only while it plays sound. This one plays silence, and
// lets others sound at the same time, so that a video in another app does not end the film on the TV.

static AVAudioPlayer *silence;
static BOOL awake;
static uint32_t rests;

/// This phone's own player went on behind a locked screen.
static BOOL behind, held;

/// While this phone feeds a TV, what the TV says goes on being heard behind a locked screen: the next picture and the
/// next episode depend on it. So do they on what its own player says. Everything else waits for the screen.
bool app_behind(int32_t code);
bool app_behind(int32_t code) { return (awake || behind) && code == APP_LINK; }

static NSData *second_of_silence(void) {
    const uint32_t rate = 8000, bytes = rate * 2, riff = 36 + bytes, sixteen = 16;
    const uint16_t pcm = 1, one = 1, two = 2, bits = 16;
    NSMutableData *d = [NSMutableData dataWithBytes:"RIFF" length:4];
    [d appendBytes:&riff length:4]; [d appendBytes:"WAVEfmt " length:8]; [d appendBytes:&sixteen length:4];
    [d appendBytes:&pcm length:2]; [d appendBytes:&one length:2]; [d appendBytes:&rate length:4]; [d appendBytes:&bytes length:4];
    [d appendBytes:&two length:2]; [d appendBytes:&bits length:2]; [d appendBytes:"data" length:4]; [d appendBytes:&bytes length:4];
    [d increaseLengthBy:bytes];
    return d;
}

static void keep_awake(void) {
    if (!awake || silence.playing) return;
    AVAudioSession *a = AVAudioSession.sharedInstance;
    [a setCategory:AVAudioSessionCategoryPlayback mode:AVAudioSessionModeDefault options:AVAudioSessionCategoryOptionMixWithOthers error:nil];
    [a setActive:YES error:nil];
    if (!silence) {
        silence = [[AVAudioPlayer alloc] initWithData:second_of_silence() error:nil];
        silence.numberOfLoops = -1;
    }
    [silence play];
}

// Its own player sounds by itself most of the time, but not while a stream opens or comes back, nor before the next episode.
// The same silence fills that, and lets nobody else sound: the lock screen shows only an app that has the sound for itself.

static AVAudioPlayer *hush;
static uint32_t holds;

static void keep_held(void) {
    if (!held || hush.playing) return;
    stage_sound(YES);
    if (!hush) {
        hush = [[AVAudioPlayer alloc] initWithData:second_of_silence() error:nil];
        hush.numberOfLoops = -1;
    }
    [hush play];
}

/// A little time without any sound, to let go of a stream.
static void moment(void) {
    UIApplication *app = UIApplication.sharedApplication;
    __block UIBackgroundTaskIdentifier time = UIBackgroundTaskInvalid;
    void (^end)(void) = ^{ if (time != UIBackgroundTaskInvalid) [app endBackgroundTask:time]; time = UIBackgroundTaskInvalid; };
    time = [app beginBackgroundTaskWithExpirationHandler:end];
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 10 * NSEC_PER_SEC), dispatch_get_main_queue(), end);
}

BOOL stage_behind(BOOL on) {
    behind = on && here_shown();
    if (!on) stage_hold(0);
    return behind;
}

void stage_hold(double seconds) {
    const uint32_t mine = ++holds;
    if (seconds <= 0) {
        if (held && behind) moment();
        held = NO;
        [hush stop];
        return;
    }
    held = YES;
    static dispatch_source_t watch; // mpv ends the session with each stream, and that silences it too
    if (!watch) {
        watch = dispatch_source_create(DISPATCH_SOURCE_TYPE_TIMER, 0, 0, dispatch_get_main_queue());
        dispatch_source_set_timer(watch, DISPATCH_TIME_NOW, NSEC_PER_SEC, NSEC_PER_SEC / 4);
        dispatch_source_set_event_handler(watch, ^{ keep_held(); });
        dispatch_resume(watch);
    }
    keep_held();
    if (isinf(seconds)) return;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(seconds * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{
        if (mine != holds) return;
        held = NO;
        [hush stop];
        stage_sound(NO); // nothing followed
    });
}

void stage_press(void) { if (behind && !held) stage_hold(20); }

static void rest_after(double seconds);

void stage_feed(BOOL on) {
    rests++;
    if (on) {
        static dispatch_source_t watch; // a phone call silences it, and nobody says so every time
        if (!watch) {
            watch = dispatch_source_create(DISPATCH_SOURCE_TYPE_TIMER, 0, 0, dispatch_get_main_queue());
            dispatch_source_set_timer(watch, DISPATCH_TIME_NOW, 2 * NSEC_PER_SEC, NSEC_PER_SEC / 2);
            dispatch_source_set_event_handler(watch, ^{ keep_awake(); });
            dispatch_resume(watch);
        }
        awake = YES;
        keep_awake();
        return;
    }
    rest_after(5); // the next episode may follow at once
}

void stage_feed_for(double seconds) {
    stage_feed(YES);
    rest_after(seconds);
}

static void rest_after(double seconds) {
    const uint32_t mine = rests;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(seconds * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{
        if (mine != rests) return;
        awake = NO;
        [silence stop];
        AVAudioSession *a = AVAudioSession.sharedInstance;
        if (a.categoryOptions & AVAudioSessionCategoryOptionMixWithOthers) [a setActive:NO withOptions:AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation error:nil];
    });
}

NSString *stage_name(void) { return UIDevice.currentDevice.name; }
void stage_sleeps(void (^asleep)(void), void (^awakes)(void)) {
    NSNotificationCenter *nc = NSNotificationCenter.defaultCenter;
    [nc addObserverForName:UIApplicationDidEnterBackgroundNotification object:nil queue:nil usingBlock:^(NSNotification *x) { (void)x; asleep(); }];
    [nc addObserverForName:UIApplicationWillEnterForegroundNotification object:nil queue:nil usingBlock:^(NSNotification *x) { (void)x; awakes(); }];
}
