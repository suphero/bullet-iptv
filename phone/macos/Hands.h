#import <AppKit/AppKit.h>
/// For measuring: moves the mouse, turns the wheel and types in this window as a person would, also while the Mac is locked.
/// "move X Y;click X Y;double;wheel DX DY;type WORDS;key CODE [cmd|shift];size W H;full;sleep;wake;wait SECONDS" — one after another.
void hands_do(NSWindow *window, NSString *what);
