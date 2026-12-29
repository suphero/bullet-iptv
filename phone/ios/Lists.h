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

/// From BoxLink: an APP_LINK_LIST text, and how to talk to the box with this fingerprint only.
void link_list(NSString *text);
nw_parameters_t link_parameters(NSString *print);
/// From Shell: takes in a list that came over a network. sure: a much shorter one too. Why not, or "". Waits.
NSString *shell_arrived(NSString *file, int64_t announced, BOOL sure);
/// From Keeper: hands the small programme guide to the screens.
void shell_guide(NSData *small);
/// Lets the person type an address. The words' keys.
void shell_enter_address(NSString *title, NSString *help, void (^done)(NSString *));
/// Asks for a server, a user name and a password and gives them by line.
void shell_enter_account(void (^done)(NSString *));
