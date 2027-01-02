#pragma once
#import <Foundation/Foundation.h>
#import <Network/Network.h>

/// Gives the screen the box from the vault and carries out what it asks of the connection (app_link).
void start_link(void (^deliver)(int code, NSData *data));
/// The text of a code: from the camera, or from a link that opened the app.
void link_code(NSString *code);
/// The same for a code that a link brought: Blood asks the person first.
void link_ask(NSString *code);
/// A key outside the app, like "toggle".
/// News of the phone's own player.
void link_own(uint32_t turn, NSData *json);
void link_press(NSString *what);
/// The system's sheet for giving a text to a device or a person; the shell has it.
void share_text(NSString *text);
/* Saves a file of this name, or reads one, with the system's own picker; nothing is told when the person thinks better of it. */
void file_save(NSString *name, NSData *data);
void file_read(void);
void link_file(NSString *what);
/* What APP_LINK_FILE says of a file that was read. */
NSString *file_told(NSData *d);
/// The person does not allow the camera.
void link_no_camera(void);
/// A connection to something at home waits: tells the app when the system is what keeps it from there, and again once it does not.
void link_waits(nw_connection_t c);
