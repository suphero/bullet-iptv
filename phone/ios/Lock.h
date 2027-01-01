#pragma once
#import "Words.h"
#import <Foundation/Foundation.h>
/// What the TV plays, in the words of `now_news` or `lock_news`; starts, changes or ends the lock screen's control.
void lock_show(NSData *news);
/// The same for what plays on this phone itself: the system's own player on the lock screen, in Here.m.
void here_show(NSData *news);
/// One press on the lock screen. `done` gets `lock_news` of what plays now, or nil when the box did not answer.
/// Needs no screen: iOS may have started the app for this press alone. Main thread.
void lock_press(NSString *what, NSString *key, void (^done)(NSString *_Nullable news));
