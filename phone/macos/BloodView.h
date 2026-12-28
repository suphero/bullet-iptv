#import <AppKit/AppKit.h>

/// One Blood screen in a window. Draws with host/mac/metal_mac.m, like the iPhone's BloodViewController. Main thread only.
@interface BloodView : NSView
/// Delivers an app event (kind 265), in order, once the screen is there.
- (void)postEvent:(int32_t)code data:(NSData *)data;
/// A key that nobody typed into the search field. True: it was used.
@property(nonatomic, copy) BOOL (^onKey)(NSEvent *key);
/// One click where no button is, told when no second one can follow; and two.
@property(nonatomic, copy) void (^onSingle)(void), (^onDouble)(void);
/// Clicks into the search field. False: there is none on this page.
- (BOOL)pressField;
/// While something is typed into the search field.
@property(nonatomic, readonly) BOOL typing;
@end
