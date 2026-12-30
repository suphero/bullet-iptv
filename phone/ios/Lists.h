#pragma once
#import <Foundation/Foundation.h>
#import <Network/Network.h>

/// Moves the list and the programme guide: from the box, to the box, or from its address. One of APP_LIST_… or APP_GUIDE_…; returns at once.
void lists_order(uint32_t what, NSData *body);
/// Tells the screens the hash of the list in use. On the store's queue.
void lists_tell_sha(void);
/// Hands the guide that was kept to the screens.
void lists_show_guide(void);
/// Forgets the addresses; for a fresh installation.
void lists_forget_address(void);
/// Another place was opened, and this one was before: its guide is shown. Returns at once.
void lists_change_guide(uint32_t before);

/// From BoxLink: an APP_LINK_LIST text, and how to talk to the box with this fingerprint only.
void link_list(NSString *text);
nw_parameters_t link_parameters(NSString *print);
/// From Keeper: takes in a list that came over a network, for this place. sure: a much shorter one too. Why not, or "". Waits.
NSString *shell_arrived(NSString *file, int64_t announced, BOOL sure, uint32_t place, NSString *answer);
/// From Keeper: hands the small programme guide to the screens.
void shell_guide(NSData *small);
/// Lets the person type an address. The words' keys.
void shell_enter_address(NSString *title, NSString *help, void (^done)(NSString *));
/// Lets the person change a name.
void shell_enter_name(NSString *title, NSString *now, void (^done)(NSString *));
/// Asks for a server, a user name and a password and gives them by line.
void shell_enter_account(void (^done)(NSString *));
