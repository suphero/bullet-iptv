#import "Stage.h"
#import <AVFoundation/AVFoundation.h>

/// What the player (phone/ios/Own.m) needs from the Apple TV.
@implementation VideoView
+ (Class)layerClass { return VideoLayer.class; }
- (CAMetalLayer *)metal { return (CAMetalLayer *)self.layer; }
- (void)show:(BOOL)shown { self.alpha = shown; }
- (void)layoutSubviews {
    [super layoutSubviews];
    if ([(VideoLayer *)self.layer take:self.bounds.size scale:UIScreen.mainScreen.nativeScale] && self.resized) self.resized();
}
@end

VideoView *stage_view(UIView *under) {
    VideoView *v = [[VideoView alloc] initWithFrame:under.bounds];
    v.autoresizingMask = UIViewAutoresizingFlexibleWidth | UIViewAutoresizingFlexibleHeight;
    v.backgroundColor = UIColor.blackColor;
    v.metal.framebufferOnly = YES;
    [under insertSubview:v atIndex:0];
    [v layoutIfNeeded];
    return v;
}
CGRect stage_place(VideoView *v, BOOL full, CGRect part) { (void)full; (void)part; return v.frame; } // always the whole screen
void stage_alone(VideoView *v, BOOL alone) { (void)v; (void)alone; }
void stage_sound(BOOL on) {
    AVAudioSession *audio = AVAudioSession.sharedInstance;
    if (!on) { [audio setActive:NO withOptions:AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation error:nil]; return; }
    [audio setCategory:AVAudioSessionCategoryPlayback mode:AVAudioSessionModeMoviePlayback options:0 error:nil];
    [audio setActive:YES error:nil];
}
void stage_awake(BOOL on) { UIApplication.sharedApplication.idleTimerDisabled = on; }
BOOL stage_behind(BOOL on) { (void)on; return NO; } // the Apple TV is left for something else to watch
void stage_hold(double seconds) { (void)seconds; }
void stage_watch(void (^left)(void (^)(void)), void (^back)(void), void (^quiet)(void)) {
    NSNotificationCenter *nc = NSNotificationCenter.defaultCenter;
    [nc addObserverForName:UIApplicationDidEnterBackgroundNotification object:nil queue:nil usingBlock:^(NSNotification *n) {
        (void)n;
        UIApplication *app = UIApplication.sharedApplication;
        __block UIBackgroundTaskIdentifier time = [app beginBackgroundTaskWithExpirationHandler:^{ [app endBackgroundTask:time]; time = UIBackgroundTaskInvalid; }];
        left(^{ if (time != UIBackgroundTaskInvalid) [app endBackgroundTask:time]; time = UIBackgroundTaskInvalid; });
    }];
    [nc addObserverForName:UIApplicationWillEnterForegroundNotification object:nil queue:nil usingBlock:^(NSNotification *n) { (void)n; back(); }];
    [nc addObserverForName:AVAudioSessionInterruptionNotification object:nil queue:NSOperationQueue.mainQueue usingBlock:^(NSNotification *n) {
        if ([n.userInfo[AVAudioSessionInterruptionTypeKey] unsignedIntegerValue] == AVAudioSessionInterruptionTypeBegan) quiet();
    }];
}
