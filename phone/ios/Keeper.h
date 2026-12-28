#pragma once
#import <Foundation/Foundation.h>
/// Keeps the list of this device (core/native/list_store.h) and the log. The same on the iPhone and the Mac.

/// One line for the log: numbers only, never a name or an address.
void note(NSString *line);
NSString *keeper_caches(void);
NSString *keeper_support(void);
/// The name under which a secret lies in the keychain.
NSString *keeper_vault(NSString *what);
/// Opens the list in use, takes in one that was put beside it, and hands it to the screen. In the background; both blocks come on the main thread.
void keeper_open(void (^tell)(int code, NSData *data), void (^done)(void));
/// Judges a file and uses it when it is good; the file is removed.
void keeper_take(NSString *file);
/// What the person said about a list that was asked about.
void keeper_accept(void);
void keeper_discard(void);
