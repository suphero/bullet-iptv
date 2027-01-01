#import "Words.h"

NSNotificationName const WordsChanged = @"WordsChanged";
static NSString *const kept = @"language";
static NSDictionary *english, *chosen;
static NSString *code;

static NSDictionary *read_words(NSString *c) {
    NSURL *u = [NSBundle.mainBundle URLForResource:c withExtension:@"json"];
    NSData *d = u ? [NSData dataWithContentsOfURL:u] : nil;
    id o = d ? [NSJSONSerialization JSONObjectWithData:d options:0 error:nil] : nil;
    return [o isKindOfClass:NSDictionary.class] ? o : @{};
}

NSString *words_device(void) {
    for (NSString *l in NSLocale.preferredLanguages) {
        NSString *c = [l componentsSeparatedByString:@"-"].firstObject;
        if (c.length && read_words(c)[@"language"]) return c;
    }
    return @"";
}

NSString *words_code(void) {
    // Kept here as well: the bars and the menu are there before the app has read its own file.
    if (!code) code = [NSUserDefaults.standardUserDefaults stringForKey:kept] ?: words_device();
    if (!code.length) code = @"en";
    return code;
}

NSString *words(NSString *key) {
    if (!english) { english = read_words(@"en"); chosen = read_words(words_code()); }
    id s = chosen[key] ?: english[key];
    return [s isKindOfClass:NSString.class] ? s : key;
}

void words_speak(NSString *c) {
    if ([c isEqual:words_code()]) return;
    code = [c copy];
    [NSUserDefaults.standardUserDefaults setObject:code forKey:kept];
    chosen = read_words(code);
    [NSNotificationCenter.defaultCenter postNotificationName:WordsChanged object:nil];
}
