#pragma once
#import <Foundation/Foundation.h>

/// An APP_LINK_SLIDE order: draws the picture beside the main thread and gives it to the server that feeds the Chromecast.
void slide_order(uint32_t n, NSData *body);
/// What is drawn, as a JPEG. `more` goes under the title, smaller. Without a file, the words alone.
NSData *slide_draw(NSData *file, NSString *title, NSString *more);
