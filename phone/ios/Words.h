#import <Foundation/Foundation.h>

/// The text with this key in the chosen language, from phone/words.
NSString *words(NSString *key);
/// The app says which language was chosen, like "tr".
void words_speak(NSString *code);
NSString *words_code(void);
/// The first language of the device that phone/words has, like "de", or an empty text.
NSString *words_device(void);
/// Posted after the language has changed.
extern NSNotificationName const WordsChanged;
