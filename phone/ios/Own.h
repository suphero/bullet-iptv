#pragma once
#import "Stage.h"

/// This device's own player. Draws into `under`, which lies below the Blood screen. Main thread only.
void own_start(AppView *under, void (^post)(uint32_t turn, NSData *json));
/// An order from Blood: open, close, pause, resume, seek, audio, subtitle, subsize, park, frame.
void own_order(uint32_t turn, NSData *json);
/// For measuring: plays these addresses one after another, `seconds` each, and notes the frames of each.
void own_measure(NSArray<NSString *> *urls, double seconds);
