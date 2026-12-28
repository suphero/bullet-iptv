#pragma once
#import <Foundation/Foundation.h>

/// Carries questions to one Samsung TV over DLNA and brings back its answers. Main thread only.
/// `up`: it is there and can be asked. `said`: the answer to `what`, as it came, or "error CODE". `down`: it is gone.
/// All three get the number of `samsung_dial`, and nothing comes for an older one.
void samsung_start(void (^up)(uint32_t gen), void (^said)(uint32_t gen, NSString *what, NSString *body), void (^down)(uint32_t gen));
void samsung_dial(uint32_t gen, NSString *host);
/// One after another, in this order.
void samsung_ask(uint32_t gen, NSString *service, NSString *what, NSString *rest);
/// What was asked before still goes out, but its answer is not told.
void samsung_hang_up(uint32_t gen);
