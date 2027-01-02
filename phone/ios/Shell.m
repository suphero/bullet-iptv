#import <UIKit/UIKit.h>
#import "Words.h"
#import "BloodViewController.h"
#import "PosterLoader.h"
#import "Keeper.h"
#import "Lists.h"
#import "Lock.h"
#import "BoxLink.h"
#import "Camera.h"
#import "Own.h"
#import "Bars.h"
#include "shell.h"
#include <mach/mach.h>
#import <UniformTypeIdentifiers/UniformTypeIdentifiers.h>

static void type_fast(UIView *view, NSString *words);

static unsigned long long memory(void) {
    task_vm_info_data_t info;
    mach_msg_type_number_t n = TASK_VM_INFO_COUNT;
    return task_info(mach_task_self(), TASK_VM_INFO, (task_info_t)&info, &n) == KERN_SUCCESS ? info.phys_footprint / 1024 : 0;
}

static __weak BloodViewController *the_screen;

/// `name`: what is there now when it is a name; nil for an address.
static void enter(NSString *title, NSString *help, NSString *name, void (^done)(NSString *)) {
    UIAlertController *a = [UIAlertController alertControllerWithTitle:words(title)
        message:help ? words(help) : nil preferredStyle:UIAlertControllerStyleAlert];
    [a addTextFieldWithConfigurationHandler:^(UITextField *f) {
        f.clearButtonMode = UITextFieldViewModeWhileEditing;
        if (name) { f.text = name; f.autocapitalizationType = UITextAutocapitalizationTypeSentences; return; }
        f.placeholder = @"http://…";
        f.keyboardType = UIKeyboardTypeURL;
        f.autocorrectionType = UITextAutocorrectionTypeNo;
        f.autocapitalizationType = UITextAutocapitalizationTypeNone;
    }];
    [a addAction:[UIAlertAction actionWithTitle:words(@"cancel") style:UIAlertActionStyleCancel handler:nil]];
    __weak UIAlertController *w = a;
    UIAlertAction *keep = [UIAlertAction actionWithTitle:words(@"save") style:UIAlertActionStyleDefault handler:^(UIAlertAction *x) { (void)x; done(w.textFields.firstObject.text ?: @""); }];
    [a addAction:keep];
    a.preferredAction = keep;
    if (!the_screen.presentedViewController) [the_screen presentViewController:a animated:YES completion:nil];
}
void shell_enter_address(NSString *title, NSString *help, void (^done)(NSString *)) { enter(title, help, nil, done); }
void shell_enter_name(NSString *title, NSString *now, void (^done)(NSString *)) { enter(title, nil, now, done); }

void shell_enter_account(void (^done)(NSString *)) {
    UIAlertController *a = [UIAlertController alertControllerWithTitle:words(@"sign_in") message:words(@"sign_in_long") preferredStyle:UIAlertControllerStyleAlert];
    NSArray<NSString *> *names = @[@"server", @"user_name", @"password"];
    for (NSUInteger i = 0; i < names.count; i++) [a addTextFieldWithConfigurationHandler:^(UITextField *f) {
        f.placeholder = words(names[i]);
        f.keyboardType = i ? UIKeyboardTypeDefault : UIKeyboardTypeURL;
        f.textContentType = i == 0 ? UITextContentTypeURL : i == 1 ? UITextContentTypeUsername : UITextContentTypePassword;
        f.secureTextEntry = i == 2;
        f.autocorrectionType = UITextAutocorrectionTypeNo;
        f.autocapitalizationType = UITextAutocapitalizationTypeNone;
    }];
    [a addAction:[UIAlertAction actionWithTitle:words(@"cancel") style:UIAlertActionStyleCancel handler:nil]];
    __weak UIAlertController *w = a;
    UIAlertAction *keep = [UIAlertAction actionWithTitle:words(@"save") style:UIAlertActionStyleDefault handler:^(UIAlertAction *x) {
        (void)x;
        done([[w.textFields valueForKey:@"text"] componentsJoinedByString:@"\n"]);
    }];
    [a addAction:keep];
    a.preferredAction = keep;
    if (!the_screen.presentedViewController) [the_screen presentViewController:a animated:YES completion:nil];
}

@interface Chooser : NSObject <UIDocumentPickerDelegate>
@end
@implementation Chooser
- (void)documentPicker:(UIDocumentPickerViewController *)picker didPickDocumentsAtURLs:(NSArray<NSURL *> *)urls {
    (void)picker;
    NSString *file = urls.firstObject.path;
    if (!file) return;
    keeper_take(file);
}
@end

/// For the backup: saves the file it was given, or reads the one that was chosen.
@interface Filer : NSObject <UIDocumentPickerDelegate>
@property(nonatomic) NSURL *saving;
@end
@implementation Filer
- (void)documentPicker:(UIDocumentPickerViewController *)picker didPickDocumentsAtURLs:(NSArray<NSURL *> *)urls {
    (void)picker;
    if (self.saving) { [self clean]; link_file(@"saved"); return; }
    NSURL *file = urls.firstObject;
    if (!file) return;
    NSNumber *size = nil;
    [file getResourceValue:&size forKey:NSURLFileSizeKey error:nil];
    link_file(size.longLongValue > 4 << 20 ? @"big" : file_told([NSData dataWithContentsOfURL:file]));
    [NSFileManager.defaultManager removeItemAtURL:file error:nil]; // a copy
}
- (void)documentPickerWasCancelled:(UIDocumentPickerViewController *)picker { (void)picker; [self clean]; }
- (void)clean { if (self.saving) [NSFileManager.defaultManager removeItemAtURL:self.saving error:nil]; self.saving = nil; }
@end
static void file_pick(NSURL *saving) {
    static Filer *filer;
    if (!filer) filer = [Filer new];
    if (the_screen.presentedViewController) return;
    [filer clean];
    filer.saving = saving;
    UIDocumentPickerViewController *p = saving ? [[UIDocumentPickerViewController alloc] initForExportingURLs:@[ saving ] asCopy:YES] : [[UIDocumentPickerViewController alloc] initForOpeningContentTypes:@[ UTTypeItem ] asCopy:YES];
    p.delegate = filer;
    [the_screen presentViewController:p animated:YES completion:nil];
}
void file_save(NSString *name, NSData *data) {
    dispatch_async(dispatch_get_main_queue(), ^{
        NSURL *at = [NSURL fileURLWithPath:[NSTemporaryDirectory() stringByAppendingPathComponent:name]];
        if ([data writeToURL:at options:NSDataWritingAtomic error:nil]) file_pick(at); else link_file(@"failed");
    });
}
void file_read(void) { dispatch_async(dispatch_get_main_queue(), ^{ file_pick(nil); }); }

void share_text(NSString *text) {
    dispatch_async(dispatch_get_main_queue(), ^{
        NSURL *link = [NSURL URLWithString:text];
        if (!link || the_screen.presentedViewController) return;
        // As a link it opens Bullet IPTV on a Mac that gets it over AirDrop; copied, it can be pasted there.
        UIActivityViewController *sheet = [[UIActivityViewController alloc] initWithActivityItems:@[ link ] applicationActivities:nil];
        sheet.popoverPresentationController.sourceView = the_screen.view;
        const CGSize s = the_screen.view.bounds.size;
        sheet.popoverPresentationController.sourceRect = CGRectMake(s.width / 2, s.height / 2, 1, 1);
        [the_screen presentViewController:sheet animated:YES completion:nil];
    });
}
void app_ask(uint32_t what) {
    if (what == APP_ASK_ACCEPT) keeper_accept();
    else if (what == APP_ASK_DISCARD) keeper_discard();
    else if (what == APP_ASK_PRIVACY || what == APP_ASK_LICENCES) dispatch_async(dispatch_get_main_queue(), ^{
        NSURL *page = [NSURL URLWithString:what == APP_ASK_PRIVACY ? @APP_PAGE_PRIVACY : @APP_PAGE_LICENCES];
        [UIApplication.sharedApplication openURL:page options:@{} completionHandler:nil];
    });
    else if (what == APP_ASK_SETTINGS) dispatch_async(dispatch_get_main_queue(), ^{
        [UIApplication.sharedApplication openURL:[NSURL URLWithString:UIApplicationOpenSettingsURLString] options:@{} completionHandler:nil];
    });
    else if (what == APP_ASK_SCAN) dispatch_async(dispatch_get_main_queue(), ^{ scan_code(the_screen); });
    else if (what == APP_ASK_CHOOSE) dispatch_async(dispatch_get_main_queue(), ^{
        static Chooser *chooser;
        if (!chooser) chooser = [Chooser new];
        // A copy: the chosen file itself stays where it is.
        UIDocumentPickerViewController *p = [[UIDocumentPickerViewController alloc] initForOpeningContentTypes:@[ UTTypeItem ] asCopy:YES];
        p.delegate = chooser;
        if (!the_screen.presentedViewController) [the_screen presentViewController:p animated:YES completion:nil];
    });
}

/// Opens the list in use, takes in one that was put beside it, and hands it to the screen. In the background.
static void load_list(BloodViewController *screen) {
    the_screen = screen;
    keeper_open(^(int code, NSData *data) { [the_screen postEvent:code data:data]; }, ^{
        // For measuring: "scroll 0|1|2" moves the page down, sideways or both for ten seconds.
        NSArray<NSString *> *args = NSProcessInfo.processInfo.arguments;
        const NSUInteger tab = [args indexOfObject:@"tab"];
        if (tab != NSNotFound && tab + 1 < args.count) {
            const uint8_t n[2] = { (uint8_t)args[tab + 1].intValue, [args containsObject:@"first"] ? 1 : [args containsObject:@"devices"] ? 2 : [args containsObject:@"play"] ? 3 : [args containsObject:@"recs"] ? 5 : [args containsObject:@"playhere"] ? 4 : 0 };
            NSMutableData *d = [NSMutableData dataWithBytes:n length:2];
            const NSUInteger type = [args indexOfObject:@"type"];
            if (type != NSNotFound && type + 1 < args.count) [d appendData:[args[type + 1] dataUsingEncoding:NSUTF8StringEncoding]];
            [screen postEvent:APP_OPEN_TAB data:d];
        }
        // "box CODE" pairs with a code as if it was scanned.
        const NSUInteger box = [args indexOfObject:@"box"];
        if (box != NSNotFound && box + 1 < args.count) link_code(args[box + 1]);
        // For measuring: "instead ADDRESS" plays this in place of whatever is chosen from the list.
        const NSUInteger instead = [args indexOfObject:@"instead"];
        if (instead != NSNotFound && instead + 1 < args.count) app_instead = strdup(args[instead + 1].UTF8String);
        // For measuring: "press toggle,on,level 40" presses these from the fifth second on, one a second.
        const NSUInteger keys = [args indexOfObject:@"press"];
        if (keys != NSNotFound && keys + 1 < args.count) {
            int64_t when = 5;
            for (NSString *key in [args[keys + 1] componentsSeparatedByString:@","])
                dispatch_after(dispatch_time(DISPATCH_TIME_NOW, when++ * NSEC_PER_SEC), dispatch_get_main_queue(), ^{ link_press(key); });
        }
        // For measuring: "clips SECONDS URL,URL" plays these on this device.
        const NSUInteger clips = [args indexOfObject:@"clips"];
        if (clips != NSNotFound && clips + 2 < args.count) own_measure([args[clips + 2] componentsSeparatedByString:@","], args[clips + 1].doubleValue);
        // For measuring: "lock SECONDS WORD,WORD KEY" presses these as the lock screen does, after so many seconds.
        const NSUInteger lock = [args indexOfObject:@"lock"];
        if (lock != NSNotFound && lock + 3 < args.count) {
            // A real press gets time from iOS also in the background; this one has to ask for it.
            __block UIBackgroundTaskIdentifier task = [UIApplication.sharedApplication beginBackgroundTaskWithExpirationHandler:^{ [UIApplication.sharedApplication endBackgroundTask:task]; }];
            NSArray<NSString *> *all = [args[lock + 2] componentsSeparatedByString:@","];
            NSString *key = args[lock + 3];
            [all enumerateObjectsUsingBlock:^(NSString *what, NSUInteger i, BOOL *stop) {
                (void)stop;
                dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)((args[lock + 1].doubleValue + 1.5 * i) * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{
                    const CFTimeInterval t = CACurrentMediaTime();
                    const BOOL behind = UIApplication.sharedApplication.applicationState == UIApplicationStateBackground;
                    lock_press(what, key, ^(NSString *news) {
                        note([NSString stringWithFormat:@"LOCK %@ behind=%d ms=%.0f now=%@", what, behind, (CACurrentMediaTime() - t) * 1000, news ? [news componentsSeparatedByString:@"\n"][0] : @"no answer"]);
                    });
                });
            }];
        }
        // For measuring: "fast WORDS" types them with 5 ms between the letters and notes whether they arrived in order.
        const NSUInteger fast = [args indexOfObject:@"fast"];
        if (fast != NSNotFound && fast + 1 < args.count) type_fast(screen.view, args[fast + 1]);
        const NSUInteger at = [args indexOfObject:@"scroll"];
        if (at == NSNotFound || at + 1 >= args.count) return;
        const uint8_t way = (uint8_t)args[at + 1].intValue;
        UIApplication.sharedApplication.idleTimerDisabled = YES;
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 2 * NSEC_PER_SEC), dispatch_get_main_queue(), ^{
            note([NSString stringWithFormat:@"APP memory kb=%llu", memory()]);
            [screen postEvent:APP_SCROLL_TEST data:[NSData dataWithBytes:&way length:1]];
            dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 11 * NSEC_PER_SEC), dispatch_get_main_queue(), ^{
                note([NSString stringWithFormat:@"APP memory kb=%llu", memory()]);
            });
        });
    });
}

/// The search field is painted, not a system one: a long press on it brings up the system's own copy and paste menu.
@interface PasteMenu : NSObject <UIEditMenuInteractionDelegate, UIGestureRecognizerDelegate>
@property(nonatomic, weak) UIView *view;
@property(nonatomic) UIEditMenuInteraction *menu;
@end

@implementation PasteMenu
- (instancetype)initWithView:(UIView *)view {
    self = [super init];
    _view = view;
    _menu = [[UIEditMenuInteraction alloc] initWithDelegate:self];
    UILongPressGestureRecognizer *press = [[UILongPressGestureRecognizer alloc] initWithTarget:self action:@selector(pressed:)];
    press.delegate = self;
    [view addGestureRecognizer:press];
    return self;
}
- (UITextField *)input {
    NSMutableArray<UIView *> *all = [NSMutableArray arrayWithObject:_view];
    for (NSUInteger i = 0; i < all.count; i++) {
        if ([all[i] isKindOfClass:UITextField.class]) return (UITextField *)all[i];
        [all addObjectsFromArray:all[i].subviews];
    }
    return nil;
}
// Only at the top, where the field is, and only while it is being typed in.
- (BOOL)gestureRecognizerShouldBegin:(UIGestureRecognizer *)g {
    return self.input.isFirstResponder && [g locationInView:_view].y < _view.safeAreaInsets.top + 130;
}
- (void)pressed:(UILongPressGestureRecognizer *)g {
    UITextField *input = self.input;
    if (g.state != UIGestureRecognizerStateBegan || !input) return;
    // On the hidden field itself: the system looks for the commands from there on.
    if (_menu.view != input) [input addInteraction:_menu];
    [_menu presentEditMenuWithConfiguration:[UIEditMenuConfiguration configurationWithIdentifier:nil sourcePoint:[g locationInView:input]]];
    note([NSString stringWithFormat:@"APP menu strings=%d text=%d", UIPasteboard.generalPasteboard.hasStrings, input.hasText]);
}
- (UIMenu *)editMenuInteraction:(UIEditMenuInteraction *)m menuForConfiguration:(UIEditMenuConfiguration *)c suggestedActions:(NSArray<UIMenuElement *> *)suggested {
    UITextField *input = self.input;
    NSMutableArray<UIMenuElement *> *all = [NSMutableArray array];
    // Commands of the system: they reach the hidden field, and pasting this way needs no question.
    if (UIPasteboard.generalPasteboard.hasStrings) [all addObject:[UICommand commandWithTitle:words(@"paste") image:nil action:@selector(paste:) propertyList:nil]];
    if (input.hasText) [all addObject:[UICommand commandWithTitle:words(@"select_all") image:nil action:@selector(selectAll:) propertyList:nil]];
    if (input.selectedTextRange && !input.selectedTextRange.isEmpty) [all addObject:[UICommand commandWithTitle:words(@"copy") image:nil action:@selector(copy:) propertyList:nil]];
    return [UIMenu menuWithChildren:all];
}
@end

@interface AppDelegate : UIResponder <UIApplicationDelegate>
@end
@interface SceneDelegate : UIResponder <UIWindowSceneDelegate>
@property(nonatomic) UIWindow *window;
@end

@implementation AppDelegate
@end

static UITextField *field_in(UIView *v) {
    if ([v isKindOfClass:UITextField.class]) return (UITextField *)v;
    for (UIView *u in v.subviews) { UITextField *f = field_in(u); if (f) return f; }
    return nil;
}

static void type_fast(UIView *view, NSString *words) {
    UITextField *f = field_in(view);
    __block int64_t ms = 3000;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 2 * NSEC_PER_SEC), dispatch_get_main_queue(), ^{ note([NSString stringWithFormat:@"APP fast field=%d focus=%d", f != nil, f.isFirstResponder]); });
    [words enumerateSubstringsInRange:NSMakeRange(0, words.length) options:NSStringEnumerationByComposedCharacterSequences
                           usingBlock:^(NSString *c, NSRange r, NSRange e, BOOL *stop) {
        (void)r; (void)e; (void)stop;
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, ms * NSEC_PER_MSEC), dispatch_get_main_queue(), ^{ [f insertText:c]; });
        ms += 5;
    }];
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (ms + 500) * NSEC_PER_MSEC), dispatch_get_main_queue(), ^{
        note([NSString stringWithFormat:@"APP fast letters=%lu same=%d", (unsigned long)words.length, [f.text isEqualToString:words]]);
    });
}

/// The Blood screen decides whether the line at the bottom is seen.
@interface RootViewController : UIViewController
@end
@implementation RootViewController
- (UIViewController *)childViewControllerForHomeIndicatorAutoHidden { return self.childViewControllers.firstObject; }
@end

@implementation SceneDelegate
- (void)scene:(UIScene *)scene willConnectToSession:(UISceneSession *)session options:(UISceneConnectionOptions *)options {
    (void)session;
    NSURL *caches = [NSFileManager.defaultManager URLsForDirectory:NSCachesDirectory inDomains:NSUserDomainMask].firstObject;
    self.window = [[UIWindow alloc] initWithWindowScene:(UIWindowScene *)scene];
    self.window.overrideUserInterfaceStyle = UIUserInterfaceStyleDark;
    BloodViewController *screen = [[BloodViewController alloc] initWithSnapshotURL:[caches URLByAppendingPathComponent:@"screen.bin"]];
    // The video lies under the Blood screen, which leaves it uncovered while something plays here.
    UIViewController *root = [RootViewController new];
    root.view.backgroundColor = UIColor.blackColor;
    UIView *video = [[UIView alloc] initWithFrame:root.view.bounds];
    [root.view addSubview:video];
    [root addChildViewController:screen];
    screen.view.frame = root.view.bounds;
    video.autoresizingMask = screen.view.autoresizingMask = UIViewAutoresizingFlexibleWidth | UIViewAutoresizingFlexibleHeight;
    [root.view addSubview:screen.view];
    [screen didMoveToParentViewController:root];
    self.window.rootViewController = root;
    bars_start(root.view, ^(uint8_t what) { [screen postEvent:APP_BAR data:[NSData dataWithBytes:&what length:1]]; },
        ^(uint8_t n) { const uint8_t d[2] = { n, 0 }; [screen postEvent:APP_OPEN_TAB data:[NSData dataWithBytes:d length:2]]; },
        ^(uint8_t phase, CGFloat x) {
            const uint16_t at = (uint16_t)MIN(65535, lrint(x / blood_zoom * 16));
            const uint8_t d[3] = { phase, (uint8_t)at, (uint8_t)(at >> 8) };
            [screen postEvent:APP_EDGE data:[NSData dataWithBytes:d length:3]];
        });
    own_start(video, ^(uint32_t turn, NSData *json) { link_own(turn, json); });
    [self.window makeKeyAndVisible];
    start_posters(^(NSData *payload) { [screen postEvent:APP_POSTER data:payload]; });
    static PasteMenu *paste;
    paste = [[PasteMenu alloc] initWithView:screen.view];
    __weak UIWindow *window = self.window; __weak BloodViewController *weak_screen = screen;
    screen.edgesChanged = ^{
        const UIEdgeInsets e = window.safeAreaInsets;
        const uint8_t d[2] = { (uint8_t)lrint(e.bottom / blood_zoom), (uint8_t)lrint(e.top / blood_zoom) };
        [weak_screen postEvent:APP_GLASS data:[NSData dataWithBytes:d length:2]];
    };
    screen.edgesChanged();
    start_link(^(int code, NSData *data) { [weak_screen postEvent:code data:data]; }); // the box first: what is chosen at once needs to know it
    load_list(screen);
    [self scene:scene openURLContexts:options.URLContexts];
}
/// iptvbox://pair… opened from the camera app.
- (void)scene:(UIScene *)scene openURLContexts:(NSSet<UIOpenURLContext *> *)urls {
    (void)scene;
    NSURL *u = urls.anyObject.URL;
    if ([u.scheme isEqualToString:@"iptvbox"]) link_ask(u.absoluteString);
}
@end

int main(int argc, char *argv[]) {
    @autoreleasepool { return UIApplicationMain(argc, argv, nil, @"AppDelegate"); }
}
