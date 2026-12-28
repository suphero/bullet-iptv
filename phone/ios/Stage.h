#pragma once
/// What the device's own player (Own.m) needs from the system around it. Stage.m is the iPhone's, macos/Stage.m the Mac's.
#import <TargetConditionals.h>
#import <QuartzCore/QuartzCore.h>
#if TARGET_OS_OSX
#import <AppKit/AppKit.h>
typedef NSView AppView;
#else
#import <UIKit/UIKit.h>
typedef UIView AppView;
#endif

/// mpv draws into this layer from its own thread.
@interface VideoLayer : CAMetalLayer
@property (atomic) CGSize fit;
- (BOOL)take:(CGSize)points scale:(CGFloat)k;
@end

@interface VideoView : AppView
/// The layer has another size. The view alone sets it.
@property (copy) void (^resized)(void);
@property (nonatomic, readonly) CAMetalLayer *metal;
- (void)show:(BOOL)shown;
@end

/// Puts a black view for the picture into `under`, which lies below the Blood screen.
VideoView *stage_view(AppView *under);
/// Moves the picture: all of the screen, or this part of Blood's page. Where it will lie.
CGRect stage_place(VideoView *view, BOOL full, CGRect part);
/// Whether a film has the screen for itself.
void stage_alone(VideoView *view, BOOL alone);
#if TARGET_OS_OSX
BOOL stage_is_alone(void);
#endif
/// The sound is this player's alone.
void stage_sound(BOOL on);
/// The screen stays lit.
void stage_awake(BOOL on);
/// left: the app will not run on; it has until `done`. back: it runs again. quiet: a call, or the headphones were pulled out.
void stage_watch(void (^left)(void (^done)(void)), void (^back)(void), void (^quiet)(void));
/// A Chromecast is fed from here: the app runs on although nobody looks at it.
void stage_feed(BOOL on);
/// The same for so many seconds, unless it is said again.
void stage_feed_for(double seconds);
/// What the box calls this device.
NSString *stage_name(void);
/// The connections do not live through this.
void stage_sleeps(void (^asleep)(void), void (^awakes)(void));
