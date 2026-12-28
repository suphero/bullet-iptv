#import "Hands.h"

static NSPoint at;
static int clicks = 1;
static NSEvent *mouse(NSWindow *w, NSEventType t) {
    return [NSEvent mouseEventWithType:t location:NSMakePoint(at.x, w.contentView.frame.size.height - at.y) modifierFlags:0 timestamp:NSProcessInfo.processInfo.systemUptime
                          windowNumber:w.windowNumber context:nil eventNumber:0 clickCount:clicks pressure:1];
}
static void key(NSWindow *w, NSString *c, unsigned short code, NSEventModifierFlags f) {
    NSEvent *e = [NSEvent keyEventWithType:NSEventTypeKeyDown location:NSZeroPoint modifierFlags:f timestamp:NSProcessInfo.processInfo.systemUptime
                              windowNumber:w.windowNumber context:nil characters:c charactersIgnoringModifiers:c isARepeat:NO keyCode:code];
    if (!(f & NSEventModifierFlagCommand) || ![NSApp.mainMenu performKeyEquivalent:e]) [w sendEvent:e];
}
static void step(NSWindow *w, NSArray<NSString *> *all, NSUInteger i) {
    if (i >= all.count) return;
    NSArray<NSString *> *a = [[all[i] stringByTrimmingCharactersInSet:NSCharacterSet.whitespaceCharacterSet] componentsSeparatedByString:@" "];
    double (^n)(NSUInteger) = ^(NSUInteger k) { return k < a.count ? a[k].doubleValue : 0; };
    NSString *rest = a.count > 1 ? [[a subarrayWithRange:NSMakeRange(1, a.count - 1)] componentsJoinedByString:@" "] : @"";
    double wait = 0.05;
    if ([a[0] isEqual:@"move"] || [a[0] isEqual:@"click"]) {
        at = NSMakePoint(n(1), n(2));
        NSView *under = [w.contentView hitTest:NSMakePoint(at.x, w.contentView.frame.size.height - at.y)];
        [under mouseMoved:mouse(w, NSEventTypeMouseMoved)];
        if ([a[0] isEqual:@"click"]) { [w sendEvent:mouse(w, NSEventTypeLeftMouseDown)]; [w sendEvent:mouse(w, NSEventTypeLeftMouseUp)]; }
    } else if ([a[0] isEqual:@"double"]) { // where the pointer is
        for (clicks = 1; clicks <= 2; clicks++) { [w sendEvent:mouse(w, NSEventTypeLeftMouseDown)]; [w sendEvent:mouse(w, NSEventTypeLeftMouseUp)]; }
        clicks = 1;
    } else if ([a[0] isEqual:@"wheel"]) {
        CGEventRef g = CGEventCreateScrollWheelEvent(NULL, kCGScrollEventUnitPixel, 2, (int32_t)n(2), (int32_t)n(1));
        const NSPoint p = [w convertPointToScreen:NSMakePoint(at.x, w.contentView.frame.size.height - at.y)];
        CGEventSetLocation(g, CGPointMake(p.x, NSScreen.screens[0].frame.size.height - p.y));
        NSEvent *e = [NSEvent eventWithCGEvent:g];
        CFRelease(g);
        [[w.contentView hitTest:NSMakePoint(at.x, w.contentView.frame.size.height - at.y)] scrollWheel:e];
        wait = 0.02;
    } else if ([a[0] isEqual:@"type"]) {
        [rest enumerateSubstringsInRange:NSMakeRange(0, rest.length) options:NSStringEnumerationByComposedCharacterSequences
                              usingBlock:^(NSString *c, NSRange r, NSRange x, BOOL *stop) { (void)r; (void)x; (void)stop; key(w, c, 0, 0); }];
    } else if ([a[0] isEqual:@"key"]) {
        static NSDictionary *names;
        if (!names) names = @{ @"53": @"\x1b", @"51": @"\x7f", @"49": @" ", @"36": @"\r", @"48": @"\t", @"123": @"\uF702", @"124": @"\uF703", @"125": @"\uF701", @"126": @"\uF700" };
        const BOOL cmd = [a containsObject:@"cmd"], shift = [a containsObject:@"shift"];
        key(w, names[a[1]] ?: a[1], (unsigned short)n(1), (cmd ? NSEventModifierFlagCommand : 0) | (shift ? NSEventModifierFlagShift : 0));
    } else if ([a[0] isEqual:@"size"]) [w setContentSize:NSMakeSize(n(1), n(2))];
    else if ([a[0] isEqual:@"full"]) { [w toggleFullScreen:nil]; wait = 1.5; }
    else if ([a[0] isEqual:@"wait"]) wait = n(1);
    // Says so without doing it: the Mac that measures has to stay awake.
    else if ([a[0] isEqual:@"sleep"]) [NSWorkspace.sharedWorkspace.notificationCenter postNotificationName:NSWorkspaceWillSleepNotification object:nil];
    else if ([a[0] isEqual:@"wake"]) [NSWorkspace.sharedWorkspace.notificationCenter postNotificationName:NSWorkspaceDidWakeNotification object:nil];
    // A timer and not the main queue, which would stand still while the app waits in "sleep".
    [NSTimer scheduledTimerWithTimeInterval:wait repeats:NO block:^(NSTimer *t) { (void)t; step(w, all, i + 1); }];
}
void hands_do(NSWindow *w, NSString *what) { step(w, [what componentsSeparatedByString:@";"], 0); }
