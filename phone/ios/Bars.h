#pragma once
#import "Stage.h"

/// The system's glass over the lists: tabs, what plays on the TV, settings, device, the way back.
/// `touched` gets 0 the strip, 1 its button, 2 device, 3 settings, 4 back, 5 stop; `tab` a tab from 0. Main thread only.
void bars_start(AppView *over, void (^touched)(uint8_t what), void (^tab)(uint8_t n));
/// What Blood says about them, as JSON.
void bars_show(NSData *json);
