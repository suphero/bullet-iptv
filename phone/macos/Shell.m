#import <AppKit/AppKit.h>
#import <QuartzCore/QuartzCore.h>
#import <UniformTypeIdentifiers/UniformTypeIdentifiers.h>
#include <mach/mach.h>
#import "../ios/Words.h"
#import "BloodView.h"
#import "BoxLink.h"
#import "Hands.h"
#import "Keeper.h"
#import "Lists.h"
#import "Menu.h"
#import "Own.h"
#import "PosterLoader.h"
#include "shell.h"

static __weak BloodView *the_screen;
static __weak NSWindow *the_window;

static unsigned long long memory(void) {
    task_vm_info_data_t info;
    mach_msg_type_number_t n = TASK_VM_INFO_COUNT;
    return task_info(mach_task_self(), TASK_VM_INFO, (task_info_t)&info, &n) == KERN_SUCCESS ? info.phys_footprint / 1024 : 0;
}

void share_text(NSString *text) { (void)text; } // only a phone invites
void file_save(NSString *name, NSData *data) {
    dispatch_async(dispatch_get_main_queue(), ^{
        NSSavePanel *p = [NSSavePanel savePanel];
        p.nameFieldStringValue = name;
        [p beginSheetModalForWindow:the_window completionHandler:^(NSModalResponse r) {
            if (r == NSModalResponseOK && p.URL) link_file([data writeToURL:p.URL options:NSDataWritingAtomic error:nil] ? @"saved" : @"failed");
        }];
    });
}
void file_read(void) {
    dispatch_async(dispatch_get_main_queue(), ^{
        NSOpenPanel *p = [NSOpenPanel openPanel];
        p.prompt = words(@"choose");
        [p beginSheetModalForWindow:the_window completionHandler:^(NSModalResponse r) {
            if (r != NSModalResponseOK || !p.URL) return;
            NSNumber *size = nil;
            [p.URL getResourceValue:&size forKey:NSURLFileSizeKey error:nil];
            link_file(size.longLongValue > 4 << 20 ? @"big" : file_told([NSData dataWithContentsOfURL:p.URL]));
        }];
    });
}
void app_ask(uint32_t what) {
    if (what == APP_ASK_ACCEPT) keeper_accept();
    else if (what == APP_ASK_DISCARD) keeper_discard();
    else if (what == APP_ASK_PRIVACY || what == APP_ASK_LICENCES) dispatch_async(dispatch_get_main_queue(), ^{
        NSURL *page = [NSURL URLWithString:what == APP_ASK_PRIVACY ? @APP_PAGE_PRIVACY : @APP_PAGE_LICENCES];
        [NSWorkspace.sharedWorkspace openURL:page];
    });
    else if (what == APP_ASK_SETTINGS) dispatch_async(dispatch_get_main_queue(), ^{
        // macOS 27 has no address for its Local Network page: this is the one above it, and the notice says where to go on.
        [NSWorkspace.sharedWorkspace openURL:[NSURL URLWithString:@"x-apple.systempreferences:com.apple.settings.PrivacySecurity.extension"]];
    });
    else if (what == APP_ASK_SCAN) dispatch_async(dispatch_get_main_queue(), ^{
        // No camera here: the link a phone made was copied.
        NSString *text = [NSPasteboard.generalPasteboard stringForType:NSPasteboardTypeString] ?: [NSURL URLFromPasteboard:NSPasteboard.generalPasteboard].absoluteString ?: @"";
        link_code([text stringByTrimmingCharactersInSet:NSCharacterSet.whitespaceAndNewlineCharacterSet]);
    });
    else if (what == APP_ASK_CHOOSE) dispatch_async(dispatch_get_main_queue(), ^{
        NSOpenPanel *p = [NSOpenPanel openPanel];
        p.message = words(@"choose_list_file_mac");
        p.prompt = words(@"choose");
        [p beginSheetModalForWindow:the_window completionHandler:^(NSModalResponse r) {
            if (r != NSModalResponseOK || !p.URL) return;
            // A copy: the chosen file itself stays where it is.
            NSString *copy = [keeper_caches() stringByAppendingPathComponent:[NSUUID.UUID.UUIDString stringByAppendingString:@".m3u"]];
            if ([NSFileManager.defaultManager copyItemAtPath:p.URL.path toPath:copy error:nil]) keeper_take(copy);
        }];
    });
}

/// `name`: what is there now when it is a name; nil for an address.
static void enter(NSString *title, NSString *help, NSString *name, void (^done)(NSString *)) {
    NSAlert *a = [NSAlert new];
    a.messageText = words(title);
    a.informativeText = help ? words(help) : @"";
    [a addButtonWithTitle:words(@"save")];
    [a addButtonWithTitle:words(@"cancel")];
    NSTextField *f = [[NSTextField alloc] initWithFrame:NSMakeRect(0, 0, 340, 24)];
    if (name) f.stringValue = name; else f.placeholderString = @"http://…";
    f.usesSingleLineMode = YES;
    a.accessoryView = f;
    a.window.initialFirstResponder = f;
    [a beginSheetModalForWindow:the_window completionHandler:^(NSModalResponse r) { if (r == NSAlertFirstButtonReturn) done(f.stringValue); }];
}
void shell_enter_address(NSString *title, NSString *help, void (^done)(NSString *)) { enter(title, help, nil, done); }
void shell_enter_name(NSString *title, NSString *now, void (^done)(NSString *)) { enter(title, nil, now, done); }
void shell_enter_account(void (^done)(NSString *)) {
    NSAlert *a = [NSAlert new];
    a.messageText = words(@"sign_in");
    a.informativeText = words(@"sign_in_long");
    [a addButtonWithTitle:words(@"save")];
    [a addButtonWithTitle:words(@"cancel")];
    NSView *all = [[NSView alloc] initWithFrame:NSMakeRect(0, 0, 340, 88)];
    NSArray<NSString *> *names = @[@"server", @"user_name", @"password"];
    NSMutableArray<NSTextField *> *fields = [NSMutableArray new];
    for (NSUInteger i = 0; i < names.count; i++) {
        NSTextField *f = [[(i == 2 ? NSSecureTextField.class : NSTextField.class) alloc] initWithFrame:NSMakeRect(0, 64 - 32.0 * i, 340, 24)];
        f.placeholderString = words(names[i]);
        f.usesSingleLineMode = YES;
        [all addSubview:f];
        if (i) fields.lastObject.nextKeyView = f;
        [fields addObject:f];
    }
    a.accessoryView = all;
    a.window.initialFirstResponder = fields.firstObject;
    [a beginSheetModalForWindow:the_window completionHandler:^(NSModalResponse r) {
        if (r == NSAlertFirstButtonReturn) done([[fields valueForKey:@"stringValue"] componentsJoinedByString:@"\n"]);
    }];
}
// The Mac has neither the phone's glass bars nor its lock screen.
void bars_show(NSData *json) { (void)json; }
void lock_show(NSData *news) { (void)news; }
void here_show(NSData *news) { (void)news; }

static NSString *after(NSString *word) {
    NSArray<NSString *> *all = NSProcessInfo.processInfo.arguments;
    const NSUInteger at = [all indexOfObject:word];
    return at != NSNotFound && at + 1 < all.count ? all[at + 1] : nil;
}

/// The same words as on the iPhone, for measuring: tab N [type WORDS], scroll 0|1|2.
static void measure(void) {
#ifndef APP_STORE
    if (after(@"address")) link_list([@"address\n" stringByAppendingString:after(@"address")]);
    if (after(@"tab")) {
        NSArray<NSString *> *all = NSProcessInfo.processInfo.arguments;
        const uint8_t n[2] = { (uint8_t)after(@"tab").intValue, [all containsObject:@"first"] ? 1 : [all containsObject:@"devices"] ? 2 : 0 };
        NSMutableData *d = [NSMutableData dataWithBytes:n length:2];
        if (after(@"type")) [d appendData:[after(@"type") dataUsingEncoding:NSUTF8StringEncoding]];
        [the_screen postEvent:APP_OPEN_TAB data:d];
    }
    if (after(@"press")) {
        int64_t when = 5;
        for (NSString *key in [after(@"press") componentsSeparatedByString:@","])
            dispatch_after(dispatch_time(DISPATCH_TIME_NOW, when++ * NSEC_PER_SEC), dispatch_get_main_queue(), ^{ link_press(key); });
    }
    if (after(@"clips")) { // "clips SECONDS URL,URL" plays these here, one after another
        NSArray<NSString *> *all = NSProcessInfo.processInfo.arguments;
        const NSUInteger at = [all indexOfObject:@"clips"];
        if (at + 2 < all.count) own_measure([all[at + 2] componentsSeparatedByString:@","], all[at + 1].doubleValue);
    }
    if (after(@"do")) hands_do(the_window, after(@"do"));
    if (after(@"scroll")) {
        const uint8_t way = (uint8_t)after(@"scroll").intValue;
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 2 * NSEC_PER_SEC), dispatch_get_main_queue(), ^{
            note([NSString stringWithFormat:@"APP memory kb=%llu", memory()]);
            [the_screen postEvent:APP_SCROLL_TEST data:[NSData dataWithBytes:&way length:1]];
            dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 11 * NSEC_PER_SEC), dispatch_get_main_queue(), ^{ note([NSString stringWithFormat:@"APP memory kb=%llu", memory()]); });
        });
    }
#endif
}

/// Counts from the top, as Blood's page does.
@interface Under : NSView
@end
@implementation Under
- (BOOL)isFlipped { return YES; }
@end

@interface AppDelegate : NSObject <NSApplicationDelegate, NSWindowDelegate>
@property(nonatomic) NSWindow *window;
@end

@implementation AppDelegate
- (void)press:(NSMenuItem *)i { link_press(i.representedObject); }
- (void)search:(id)sender {
    (void)sender;
    if (the_screen.typing || [the_screen pressField]) return;
    // The page that has the field comes first.
    link_press(@"key find");
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 150 * NSEC_PER_MSEC), dispatch_get_main_queue(), ^{ [the_screen pressField]; });
}
/// The keys without Command. While something is typed only escape comes here.
- (BOOL)key:(NSEvent *)e {
    if (e.modifierFlags & (NSEventModifierFlagCommand | NSEventModifierFlagControl | NSEventModifierFlagOption)) return NO;
    const BOOL full = self.window.styleMask & NSWindowStyleMaskFullScreen;
    switch (e.keyCode) {
    case 49: if (!e.isARepeat) link_press(@"key space"); return YES;
    case 123: link_press(@"key left"); return YES;
    case 124: link_press(@"key right"); return YES;
    case 125: link_press(@"key down"); return YES;
    case 126: link_press(@"key up"); return YES;
    case 53:
        if (full && !the_screen.typing) [self.window toggleFullScreen:nil]; else link_press(@"key escape");
        return YES;
    }
    if ([e.charactersIgnoringModifiers.lowercaseString isEqual:@"f"]) { [self.window toggleFullScreen:nil]; return YES; }
    return NO;
}
- (void)applicationDidFinishLaunching:(NSNotification *)x {
    (void)x;
    self.window = [[NSWindow alloc] initWithContentRect:NSMakeRect(0, 0, 1180, 760)
        styleMask:NSWindowStyleMaskTitled | NSWindowStyleMaskClosable | NSWindowStyleMaskMiniaturizable | NSWindowStyleMaskResizable | NSWindowStyleMaskFullSizeContentView
        backing:NSBackingStoreBuffered defer:NO];
    self.window.title = @"Bullet IPTV";
    self.window.titleVisibility = NSWindowTitleHidden;
    self.window.titlebarAppearsTransparent = YES;
    self.window.appearance = [NSAppearance appearanceNamed:NSAppearanceNameDarkAqua];
    self.window.backgroundColor = NSColor.blackColor;
    self.window.contentMinSize = NSMakeSize(380, 420);
    self.window.collectionBehavior = NSWindowCollectionBehaviorFullScreenPrimary;
    self.window.releasedWhenClosed = NO;
    self.window.delegate = self;
    NSView *root = [[NSView alloc] initWithFrame:self.window.contentLayoutRect];
    root.wantsLayer = YES;
    self.window.contentView = root;
    // The video lies under the Blood screen, which leaves it uncovered while something plays here.
    Under *video = [[Under alloc] initWithFrame:root.bounds];
    video.autoresizingMask = NSViewWidthSizable | NSViewHeightSizable;
    video.wantsLayer = YES;
    [root addSubview:video];
    BloodView *screen = [[BloodView alloc] initWithFrame:root.bounds];
    screen.autoresizingMask = NSViewWidthSizable | NSViewHeightSizable;
    [root addSubview:screen];
    the_screen = screen;
    the_window = self.window;
    NSApp.mainMenu = app_menu(self, @selector(press:), @selector(search:));
    [NSNotificationCenter.defaultCenter addObserverForName:WordsChanged object:nil queue:nil usingBlock:^(NSNotification *n) {
        (void)n; NSApp.mainMenu = app_menu(self, @selector(press:), @selector(search:));
    }];
    __weak AppDelegate *me = self;
    screen.onKey = ^(NSEvent *e) { return [me key:e]; };
    screen.onSingle = ^{ if (stage_is_alone()) link_press(@"key click"); };
    screen.onDouble = ^{ if (stage_is_alone()) [me.window toggleFullScreen:nil]; };
    [self.window center];
    [self.window setFrameAutosaveName:@"main"];
    [self.window makeFirstResponder:screen];
    [self.window makeKeyAndOrderFront:nil];
    [self frame];
    start_posters(^(NSData *payload) { [screen postEvent:APP_POSTER data:payload]; });
    own_start(video, ^(uint32_t turn, NSData *json) { link_own(turn, json); });
    if (after(@"instead")) app_instead = strdup(after(@"instead").UTF8String); // before anything is dialed or kept
    start_link(^(int code, NSData *data) { [the_screen postEvent:code data:data]; }); // the box first: what is chosen at once needs to know it
    keeper_open(^(int code, NSData *data) { [the_screen postEvent:code data:data]; }, ^{ measure(); });
}
/// The title bar lies over the page; in full screen there is none.
- (void)frame {
    const BOOL full = self.window.styleMask & NSWindowStyleMaskFullScreen;
    const uint8_t top = full ? 0 : (uint8_t)lrint(self.window.frame.size.height - NSMaxY(self.window.contentLayoutRect));
    [the_screen postEvent:APP_WINDOW data:[NSData dataWithBytes:&top length:1]];
}
- (void)windowDidEnterFullScreen:(NSNotification *)x { (void)x; [self frame]; }
- (void)windowWillExitFullScreen:(NSNotification *)x { (void)x; dispatch_async(dispatch_get_main_queue(), ^{ [self frame]; }); }
- (void)windowDidExitFullScreen:(NSNotification *)x { (void)x; [self frame]; }
/// iptvbox://pair… opened from a message or another device.
- (void)application:(NSApplication *)app openURLs:(NSArray<NSURL *> *)urls {
    (void)app;
    if ([urls.firstObject.scheme isEqual:@"iptvbox"]) link_ask(urls.firstObject.absoluteString);
}
- (BOOL)applicationShouldTerminateAfterLastWindowClosed:(NSApplication *)app { (void)app; return YES; }
- (BOOL)applicationSupportsSecureRestorableState:(NSApplication *)app { (void)app; return YES; }
@end

int main(void) {
    @autoreleasepool {
        static AppDelegate *d;
        NSApplication *app = NSApplication.sharedApplication;
        app.delegate = d = [AppDelegate new];
        [app setActivationPolicy:NSApplicationActivationPolicyRegular];
        [app run];
    }
}
