#pragma once
#import <Foundation/Foundation.h>

/// An APP_LINK_SLIDE order: draws the picture beside the main thread and gives it to the server that feeds the Chromecast.
void slide_order(uint32_t n, NSData *body);
/// What is drawn, as a JPEG. `lines`: as in slides.blood, from "whole" on.
NSData *slide_draw(NSData *file, NSArray<NSString *> *lines);
