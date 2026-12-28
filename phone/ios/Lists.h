#pragma once
#import <Foundation/Foundation.h>
#import <Network/Network.h>

/// Moves the list: from the box, to the box, or from its address. One of APP_LIST_…; returns at once.
void lists_order(uint32_t what, NSData *body);
/// Tells the screens the hash of the list in use. On the store's queue.
void lists_tell_sha(void);
/// Forgets the address; for a fresh installation.
void lists_forget_address(void);

/// From BoxLink: an APP_LINK_LIST text, and how to talk to the box with this fingerprint only.
void link_list(NSString *text);
nw_parameters_t link_parameters(NSString *print);
/// From Shell: takes in a list that came over a network. sure: a much shorter one too. Why not, or "". Waits.
NSString *shell_arrived(NSString *file, int64_t announced, BOOL sure);
/// Lets the person type an address.
void shell_enter_address(void (^done)(NSString *));
