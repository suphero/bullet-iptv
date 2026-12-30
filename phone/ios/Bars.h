#pragma once
#import "Stage.h"

/// The system's glass over the lists: tabs, what plays on the TV, settings, device, the way back.
/// `touched` gets 0 the strip, 1 its button, 2 device, 3 settings, 4 back, 5 stop; `tab` a tab from 0.
/// `edge` gets a finger from the left edge: its phase, 2 begins, 3 moves, 5 leads back, 6 does not, and how far it is
/// in points. Main thread only.
void bars_start(AppView *over, void (^touched)(uint8_t what), void (^tab)(uint8_t n), void (^edge)(uint8_t phase, CGFloat x));
/// What Blood says about them, as JSON.
void bars_show(NSData *json);
