// A temporary app: measures the list core once and shows when it is done. Numbers go to Library/Caches/measure.log.
#import <UIKit/UIKit.h>
#include "../measure.h"
static FILE *out;
static void say(const char *l) { fprintf(out, "%s\n", l); fflush(out); }
@interface Scene : UIResponder <UIWindowSceneDelegate>
@property(nonatomic) UIWindow *window;
@end
@implementation Scene
- (void)scene:(UIScene *)scene willConnectToSession:(UISceneSession *)s options:(UISceneConnectionOptions *)o {
    self.window = [[UIWindow alloc] initWithWindowScene:(UIWindowScene *)scene];
    UILabel *text = [UILabel new]; text.text = @"Ölçülüyor…"; text.textAlignment = NSTextAlignmentCenter;
    text.font = [UIFont preferredFontForTextStyle:UIFontTextStyleTitle1]; text.backgroundColor = UIColor.systemBackgroundColor;
    self.window.rootViewController = [UIViewController new]; self.window.rootViewController.view = text; [self.window makeKeyAndVisible];
    UIApplication.sharedApplication.idleTimerDisabled = YES;
    NSString *caches = NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, YES).firstObject;
    dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
        out = fopen([caches stringByAppendingPathComponent:@"measure.log"].fileSystemRepresentation, "w");
        NSString *kept = [caches stringByAppendingPathComponent:@"kept"];
        if ([NSProcessInfo.processInfo.arguments containsObject:@"start"]) measure_start(kept.fileSystemRepresentation, say);
        else {
            [NSFileManager.defaultManager removeItemAtPath:kept error:nil];
            measure([caches stringByAppendingPathComponent:@"list.m3u"].fileSystemRepresentation, caches.fileSystemRepresentation, say);
        }
        dispatch_async(dispatch_get_main_queue(), ^{ text.text = @"Bitti"; });
    });
}
@end
@interface App : UIResponder <UIApplicationDelegate>
@end
@implementation App
@end
int main(int c, char **v) { @autoreleasepool { return UIApplicationMain(c, v, nil, @"App"); } }
