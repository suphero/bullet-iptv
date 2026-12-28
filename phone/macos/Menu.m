#import "../ios/Words.h"
#import "Menu.h"

static NSMenu *under(NSMenu *bar, NSString *title) {
    NSMenuItem *i = [bar addItemWithTitle:title action:nil keyEquivalent:@""];
    return i.submenu = [[NSMenu alloc] initWithTitle:title];
}
static NSMenuItem *add(NSMenu *m, NSString *title, SEL what, NSString *key) { return [m addItemWithTitle:title action:what keyEquivalent:key]; }

NSMenu *app_menu(id target, SEL press, SEL search) {
    NSMenu *bar = [NSMenu new];
    NSMenu *m = under(bar, @"Bullet IPTV");
    add(m, words(@"menu.about"), @selector(orderFrontStandardAboutPanel:), @"");
    [m addItem:NSMenuItem.separatorItem];
    add(m, words(@"menu.hide"), @selector(hide:), @"h");
    add(m, words(@"menu.hide_others"), @selector(hideOtherApplications:), @"h").keyEquivalentModifierMask = NSEventModifierFlagCommand | NSEventModifierFlagOption;
    [m addItem:NSMenuItem.separatorItem];
    add(m, words(@"menu.quit"), @selector(terminate:), @"q");

    m = under(bar, words(@"menu.edit"));
    add(m, words(@"menu.undo"), @selector(undo:), @"z");
    add(m, words(@"menu.redo"), @selector(redo:), @"Z");
    [m addItem:NSMenuItem.separatorItem];
    add(m, words(@"menu.cut"), @selector(cut:), @"x");
    add(m, words(@"copy"), @selector(copy:), @"c");
    add(m, words(@"paste"), @selector(paste:), @"v");
    add(m, words(@"menu.select_all"), @selector(selectAll:), @"a");
    [m addItem:NSMenuItem.separatorItem];
    add(m, words(@"menu.search"), search, @"f").target = target;

    m = under(bar, words(@"menu.playback"));
    // The keys beside the names work without Command; see AppDelegate.
    NSArray<NSArray<NSString *> *> *all = @[ @[ words(@"menu.play_pause"), @"key space" ], @[ words(@"menu.back_10"), @"key left" ], @[ words(@"menu.on_10"), @"key right" ],
        @[ words(@"menu.louder"), @"key up" ], @[ words(@"menu.quieter"), @"key down" ], @[ words(@"previous"), @"prev" ], @[ words(@"next"), @"next" ], @[ words(@"stop"), @"stop" ] ];
    for (NSArray<NSString *> *one in all) {
        NSMenuItem *i = add(m, one[0], press, @"");
        i.target = target;
        i.representedObject = one[1];
    }

    m = under(bar, words(@"menu.window"));
    add(m, words(@"menu.full_screen"), @selector(toggleFullScreen:), @"f").keyEquivalentModifierMask = NSEventModifierFlagCommand | NSEventModifierFlagControl;
    add(m, words(@"menu.minimize"), @selector(performMiniaturize:), @"m");
    add(m, words(@"close"), @selector(performClose:), @"w");
    NSApp.windowsMenu = m;
    return bar;
}
