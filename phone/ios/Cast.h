#pragma once
#import <Foundation/Foundation.h>

/// Finds the Chromecasts and Samsung TVs on the network, carries Blood's messages to one of them, and runs the server that feeds it.
/// Main thread only. `post` gives Blood an event, as in shell.h.
void cast_start(void (^post)(uint8_t kind, uint32_t number, NSData *body));
/// An APP_LINK_CAST_… order or APP_LINK_SERVE.
void cast_order(uint32_t op, uint32_t number, NSData *body);
