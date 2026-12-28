#import <UIKit/UIKit.h>

/// How much larger than usual the page is drawn, for the letters of the system. Points of the page times this are points of the view.
extern CGFloat blood_zoom;

/// One Blood window per controller. Link the app's generated BloodApp.h and
/// archive, this adapter, and mac/metal_mac.m. Main thread only.
@interface BloodViewController : UIViewController
/// Called when the free space around the page changed.
@property (nonatomic, copy, nullable) void (^edgesChanged)(void);
/// While a film is watched the line at the bottom goes away until the screen is touched.
@property (nonatomic) BOOL hidesHome;
- (instancetype)initWithSnapshotURL:(NSURL *)url;
/// delivers an app event (kind 265) on the main thread, in order, once the surface is live.
- (void)postEvent:(int32_t)code data:(NSData *)data;
/// moves the list as if a finger let go at this speed (pt/s, negative goes down the list).
- (void)startFling:(double)velocity;
@end
