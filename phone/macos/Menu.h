#import <AppKit/AppKit.h>
/// The menu bar. What concerns the film goes to `press` as link_press takes it; the rest to the first responder or the delegate.
NSMenu *app_menu(id target, SEL press, SEL search);
