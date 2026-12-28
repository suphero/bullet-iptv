#import "Menu.h"

static NSMenu *under(NSMenu *bar, NSString *title) {
    NSMenuItem *i = [bar addItemWithTitle:title action:nil keyEquivalent:@""];
    return i.submenu = [[NSMenu alloc] initWithTitle:title];
}
static NSMenuItem *add(NSMenu *m, NSString *title, SEL what, NSString *key) { return [m addItemWithTitle:title action:what keyEquivalent:key]; }

NSMenu *app_menu(id target, SEL press, SEL search) {
    NSMenu *bar = [NSMenu new];
    NSMenu *m = under(bar, @"ZIPTV");
    add(m, @"ZIPTV Hakkında", @selector(orderFrontStandardAboutPanel:), @"");
    [m addItem:NSMenuItem.separatorItem];
    add(m, @"ZIPTV'yi Gizle", @selector(hide:), @"h");
    add(m, @"Diğerlerini Gizle", @selector(hideOtherApplications:), @"h").keyEquivalentModifierMask = NSEventModifierFlagCommand | NSEventModifierFlagOption;
    [m addItem:NSMenuItem.separatorItem];
    add(m, @"ZIPTV'den Çık", @selector(terminate:), @"q");

    m = under(bar, @"Düzen");
    add(m, @"Geri Al", @selector(undo:), @"z");
    add(m, @"Yinele", @selector(redo:), @"Z");
    [m addItem:NSMenuItem.separatorItem];
    add(m, @"Kes", @selector(cut:), @"x");
    add(m, @"Kopyala", @selector(copy:), @"c");
    add(m, @"Yapıştır", @selector(paste:), @"v");
    add(m, @"Tümünü Seç", @selector(selectAll:), @"a");
    [m addItem:NSMenuItem.separatorItem];
    add(m, @"Ara…", search, @"f").target = target;

    m = under(bar, @"Oynatma");
    // The keys beside the names work without Command; see AppDelegate.
    NSArray<NSArray<NSString *> *> *all = @[ @[ @"Oynat / Duraklat", @"key space" ], @[ @"10 Saniye Geri", @"key left" ], @[ @"10 Saniye İleri", @"key right" ],
        @[ @"Sesi Aç", @"key up" ], @[ @"Sesi Kıs", @"key down" ], @[ @"Önceki", @"prev" ], @[ @"Sonraki", @"next" ], @[ @"Durdur", @"stop" ] ];
    for (NSArray<NSString *> *one in all) {
        NSMenuItem *i = add(m, one[0], press, @"");
        i.target = target;
        i.representedObject = one[1];
    }

    m = under(bar, @"Pencere");
    add(m, @"Tam Ekran", @selector(toggleFullScreen:), @"f").keyEquivalentModifierMask = NSEventModifierFlagCommand | NSEventModifierFlagControl;
    add(m, @"Küçült", @selector(performMiniaturize:), @"m");
    add(m, @"Kapat", @selector(performClose:), @"w");
    NSApp.windowsMenu = m;
    return bar;
}
