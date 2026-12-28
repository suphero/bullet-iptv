#pragma once
#import <CoreGraphics/CoreGraphics.h>
#import <Foundation/Foundation.h>
/// Fetches the pictures Blood asks for on six threads. done gets an APP_POSTER payload on the main thread.
void start_posters(void (^done)(NSData *payload));
/// The file at an address, from the cache when it is there; nil when it cannot be had. Waits.
NSData *picture_file(NSURL *url);
/// The picture in a file, its longer side at most `most`; to be released. NULL when the file is broken.
CGImageRef picture_open(NSData *file, int most);
