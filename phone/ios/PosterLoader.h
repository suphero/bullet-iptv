#pragma once
#import <Foundation/Foundation.h>
/// Fetches the pictures Blood asks for on six threads. done gets an APP_POSTER payload on the main thread.
void start_posters(void (^done)(NSData *payload));
