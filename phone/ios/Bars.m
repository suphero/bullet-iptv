#import "Words.h"
#import "Bars.h"

/// Lets touches between the bars through to the lists.
@interface Overlay : UIView
@end
@implementation Overlay
- (UIView *)hitTest:(CGPoint)p withEvent:(UIEvent *)e {
    UIView *v = [super hitTest:p withEvent:e];
    return v == self ? nil : v;
}
@end

@interface Bars : NSObject <UITabBarDelegate, UIGestureRecognizerDelegate>
@end

@implementation Bars {
    Overlay *_all;
    UITabBar *_tabs;
    UIVisualEffectView *_strip;
    UILabel *_title, *_sub;
    UIButton *_play, *_stop, *_gear, *_device, *_back;
    NSLayoutConstraint *_low;
    BOOL _edge;
    CFTimeInterval _moved;
    void (^_touched)(uint8_t);
    void (^_tab)(uint8_t);
    void (^_edged)(uint8_t, CGFloat);
}

static UIFont *font(NSString *name, CGFloat size) { return [UIFont fontWithName:name size:size] ?: [UIFont systemFontOfSize:size weight:UIFontWeightSemibold]; }
static UIColor *amber(void) { return [UIColor colorWithRed:1 green:0.714 blue:0.275 alpha:1]; }
static UIColor *dark(void) { return [UIColor colorWithRed:0.059 green:0.118 blue:0.153 alpha:1]; }

/// After another language was chosen.
- (void)rename {
    NSArray *names = @[ words(@"home"), words(@"live"), words(@"tab_films"), words(@"tab_shows"), words(@"search") ];
    for (NSUInteger i = 0; i < _tabs.items.count && i < names.count; i++) _tabs.items[i].title = names[i];
    _gear.accessibilityLabel = words(@"settings");
    _device.accessibilityLabel = words(@"where_are_you_watching");
    _back.accessibilityLabel = words(@"back");
    _stop.accessibilityLabel = words(@"stop_on_the_tv");
}

- (UIButton *)button:(NSString *)symbol say:(NSString *)say what:(uint8_t)what {
    UIButtonConfiguration *c;
    if (@available(iOS 26.0, *)) c = [UIButtonConfiguration glassButtonConfiguration];
    else { c = [UIButtonConfiguration grayButtonConfiguration]; c.background.visualEffect = [UIBlurEffect effectWithStyle:UIBlurEffectStyleSystemThinMaterialDark]; }
    c.cornerStyle = UIButtonConfigurationCornerStyleCapsule;
    c.image = [UIImage systemImageNamed:symbol withConfiguration:[UIImageSymbolConfiguration configurationWithPointSize:16 weight:UIImageSymbolWeightSemibold]];
    c.baseForegroundColor = UIColor.whiteColor;
    __weak Bars *me = self;
    UIButton *b = [UIButton buttonWithConfiguration:c primaryAction:[UIAction actionWithHandler:^(UIAction *a) { (void)a; Bars *s = me; if (s) s->_touched(what); }]];
    b.accessibilityLabel = say;
    b.translatesAutoresizingMaskIntoConstraints = NO;
    [_all addSubview:b];
    [b.heightAnchor constraintEqualToConstant:44].active = YES;
    return b;
}

- (instancetype)initOver:(UIView *)over touched:(void (^)(uint8_t))touched tab:(void (^)(uint8_t))tab edge:(void (^)(uint8_t, CGFloat))edged {
    if (!(self = [super init])) return nil;
    _touched = [touched copy]; _tab = [tab copy]; _edged = [edged copy];
    _all = [[Overlay alloc] initWithFrame:over.bounds];
    _all.autoresizingMask = UIViewAutoresizingFlexibleWidth | UIViewAutoresizingFlexibleHeight;
    _all.hidden = YES;
    [over addSubview:_all];

    UIScreenEdgePanGestureRecognizer *edge = [[UIScreenEdgePanGestureRecognizer alloc] initWithTarget:self action:@selector(edge:)];
    edge.edges = UIRectEdgeLeft;
    edge.delegate = self;
    [over addGestureRecognizer:edge];

    _tabs = [UITabBar new];
    _tabs.delegate = self;
    _tabs.tintColor = UIColor.whiteColor;
    NSArray *names = @[ words(@"home"), words(@"live"), words(@"tab_films"), words(@"tab_shows"), words(@"search") ], *icons = @[ @"house.fill", @"dot.radiowaves.left.and.right", @"film.fill", @"tv.fill", @"magnifyingglass" ];
    NSMutableArray *items = [NSMutableArray array];
    for (NSUInteger i = 0; i < names.count; i++) [items addObject:[[UITabBarItem alloc] initWithTitle:names[i] image:[UIImage systemImageNamed:icons[i]] tag:(NSInteger)i]];
    _tabs.items = items;
    _tabs.translatesAutoresizingMaskIntoConstraints = NO;
    [_all addSubview:_tabs];

    UIVisualEffect *glass;
    if (@available(iOS 26.0, *)) { UIGlassEffect *g = [UIGlassEffect effectWithStyle:UIGlassEffectStyleRegular]; g.interactive = YES; glass = g; }
    else glass = [UIBlurEffect effectWithStyle:UIBlurEffectStyleSystemThinMaterialDark];
    _strip = [[UIVisualEffectView alloc] initWithEffect:glass];
    _strip.layer.cornerRadius = 28; _strip.layer.cornerCurve = kCACornerCurveContinuous; _strip.clipsToBounds = YES;
    if (@available(iOS 26.0, *)) _strip.cornerConfiguration = [UICornerConfiguration capsuleConfiguration];
    _strip.translatesAutoresizingMaskIntoConstraints = NO;
    [_strip addGestureRecognizer:[[UITapGestureRecognizer alloc] initWithTarget:self action:@selector(strip)]];
    [_all addSubview:_strip];
    UIImageView *tv = [[UIImageView alloc] initWithImage:[UIImage systemImageNamed:@"tv.fill"]];
    tv.tintColor = amber(); tv.contentMode = UIViewContentModeScaleAspectFit;
    _title = [UILabel new]; _title.font = font(@"HankenGrotesk-SemiBold", 15); _title.textColor = UIColor.whiteColor;
    _sub = [UILabel new]; _sub.font = font(@"HankenGrotesk-Regular", 12.5); _sub.textColor = [UIColor colorWithWhite:1 alpha:0.72];
    UIStackView *lines = [[UIStackView alloc] initWithArrangedSubviews:@[ _title, _sub ]];
    lines.axis = UILayoutConstraintAxisVertical; lines.spacing = 1;
    __weak Bars *me = self;
    _play = [UIButton buttonWithType:UIButtonTypeSystem primaryAction:[UIAction actionWithHandler:^(UIAction *a) { (void)a; Bars *s = me; if (s) s->_touched(1); }]];
    _stop = [UIButton buttonWithType:UIButtonTypeSystem primaryAction:[UIAction actionWithHandler:^(UIAction *a) { (void)a; Bars *s = me; if (s) s->_touched(5); }]];
    [_stop setImage:[UIImage systemImageNamed:@"stop.fill" withConfiguration:[UIImageSymbolConfiguration configurationWithPointSize:17]] forState:UIControlStateNormal];
    _stop.accessibilityLabel = words(@"stop_on_the_tv");
    _play.tintColor = _stop.tintColor = UIColor.whiteColor;
    for (UIView *v in @[ tv, lines, _play, _stop ]) { v.translatesAutoresizingMaskIntoConstraints = NO; [_strip.contentView addSubview:v]; }

    _gear = [self button:@"gearshape.fill" say:words(@"settings") what:3];
    _device = [self button:@"iphone" say:words(@"where_are_you_watching") what:2];
    _back = [self button:@"chevron.left" say:words(@"back") what:4];
    [NSNotificationCenter.defaultCenter addObserverForName:WordsChanged object:nil queue:nil usingBlock:^(NSNotification *n) { (void)n; [me rename]; }];

    UILayoutGuide *safe = _all.safeAreaLayoutGuide;
    UIView *in = _strip.contentView;
    [NSLayoutConstraint activateConstraints:@[
        [_tabs.leadingAnchor constraintEqualToAnchor:_all.leadingAnchor], [_tabs.trailingAnchor constraintEqualToAnchor:_all.trailingAnchor],
        [_tabs.bottomAnchor constraintEqualToAnchor:_all.bottomAnchor],
        [_strip.leadingAnchor constraintEqualToAnchor:_all.leadingAnchor constant:21], [_strip.trailingAnchor constraintEqualToAnchor:_all.trailingAnchor constant:-21],
        [_strip.bottomAnchor constraintEqualToAnchor:_tabs.topAnchor constant:-6], [_strip.heightAnchor constraintEqualToConstant:56],
        [tv.leadingAnchor constraintEqualToAnchor:in.leadingAnchor constant:20], [tv.centerYAnchor constraintEqualToAnchor:in.centerYAnchor], [tv.widthAnchor constraintEqualToConstant:24],
        [lines.leadingAnchor constraintEqualToAnchor:tv.trailingAnchor constant:12], [lines.centerYAnchor constraintEqualToAnchor:in.centerYAnchor],
        [lines.trailingAnchor constraintLessThanOrEqualToAnchor:_play.leadingAnchor constant:-8],
        [_stop.trailingAnchor constraintEqualToAnchor:in.trailingAnchor constant:-10], [_stop.centerYAnchor constraintEqualToAnchor:in.centerYAnchor],
        [_stop.widthAnchor constraintEqualToConstant:48], [_stop.heightAnchor constraintEqualToConstant:48],
        [_play.trailingAnchor constraintEqualToAnchor:_stop.leadingAnchor constant:-8], [_play.centerYAnchor constraintEqualToAnchor:in.centerYAnchor],
        [_play.widthAnchor constraintEqualToConstant:48], [_play.heightAnchor constraintEqualToConstant:48],
        [_device.topAnchor constraintEqualToAnchor:safe.topAnchor constant:8], [_device.trailingAnchor constraintEqualToAnchor:safe.trailingAnchor constant:-12],
        [_gear.topAnchor constraintEqualToAnchor:_device.topAnchor], [_gear.trailingAnchor constraintEqualToAnchor:_device.leadingAnchor constant:-8], [_gear.widthAnchor constraintEqualToConstant:44],
        [_back.topAnchor constraintEqualToAnchor:_device.topAnchor], [_back.leadingAnchor constraintEqualToAnchor:safe.leadingAnchor constant:12], [_back.widthAnchor constraintEqualToConstant:44],
    ]];
    return self;
}

- (void)strip { _touched(0); }
/// On a tab itself nothing lies behind: there the finger goes on to the lists.
- (BOOL)gestureRecognizerShouldBegin:(UIGestureRecognizer *)g { (void)g; return _edge; }
- (void)edge:(UIScreenEdgePanGestureRecognizer *)g {
    const CFTimeInterval now = CACurrentMediaTime();
    // iOS goes on telling the last pace of a finger that rests.
    const CGFloat x = MAX(0, [g translationInView:g.view].x), pace = now - _moved > 0.08 ? 0 : [g velocityInView:g.view].x;
    if (g.state != UIGestureRecognizerStateEnded) _moved = now;
    switch (g.state) {
        case UIGestureRecognizerStateBegan: _edged(2, x); break;
        case UIGestureRecognizerStateChanged: _edged(3, x); break;
        case UIGestureRecognizerStateEnded: _edged(pace > 300 || (pace > -300 && x > g.view.bounds.size.width * 0.35) ? 5 : 6, x); break;
        default: _edged(6, x);
    }
}
- (void)tabBar:(UITabBar *)bar didSelectItem:(UITabBarItem *)item { (void)bar; _tab((uint8_t)item.tag); }

- (void)show:(NSDictionary *)o {
    _edge = [o[@"edge"] boolValue];
    _all.hidden = ![o[@"shown"] boolValue];
    if (_all.hidden) return;
    NSUInteger n = [o[@"tab"] unsignedIntegerValue];
    if (n < _tabs.items.count && _tabs.selectedItem != _tabs.items[n]) _tabs.selectedItem = _tabs.items[n];
    _tabs.hidden = ![o[@"tabs"] boolValue];
    _back.hidden = ![o[@"back"] boolValue];
    _gear.hidden = ![o[@"gear"] boolValue];
    NSString *device = o[@"device"];
    _device.hidden = !device.length;
    if (device.length) {
        BOOL up = [o[@"up"] boolValue];
        UIButtonConfiguration *c = _device.configuration;
        if (@available(iOS 26.0, *)) c = up ? [UIButtonConfiguration prominentGlassButtonConfiguration] : [UIButtonConfiguration glassButtonConfiguration];
        c.cornerStyle = UIButtonConfigurationCornerStyleCapsule;
        UIColor *ink = up ? dark() : UIColor.whiteColor;
        c.baseForegroundColor = ink;
        if (up) c.baseBackgroundColor = amber();
        // Said outright: the glass would otherwise pick a colour by what lies under it.
        c.image = [[UIImage systemImageNamed:[o[@"tv"] boolValue] ? @"tv" : @"iphone" withConfiguration:[UIImageSymbolConfiguration configurationWithPointSize:14 weight:UIImageSymbolWeightSemibold]] imageWithTintColor:ink renderingMode:UIImageRenderingModeAlwaysOriginal];
        c.imagePadding = 6;
        c.contentInsets = NSDirectionalEdgeInsetsMake(0, 14, 0, 14);
        c.attributedTitle = [[NSAttributedString alloc] initWithString:device attributes:@{ NSFontAttributeName: font(@"HankenGrotesk-SemiBold", 15), NSForegroundColorAttributeName: ink }];
        _device.accessibilityValue = device;
        _device.configuration = c;
    }
    NSDictionary *s = [o[@"strip"] isKindOfClass:NSDictionary.class] ? o[@"strip"] : nil;
    _strip.hidden = !s;
    if (s) {
        _title.text = s[@"title"]; _sub.text = s[@"sub"]; _sub.hidden = ![s[@"sub"] length];
        BOOL on = [s[@"on"] boolValue];
        [_play setImage:[UIImage systemImageNamed:on ? @"pause.fill" : @"play.fill" withConfiguration:[UIImageSymbolConfiguration configurationWithPointSize:20]] forState:UIControlStateNormal];
        _play.accessibilityLabel = on ? words(@"pause") : words(@"resume");
    }
}
@end

static Bars *bars;

void bars_start(UIView *over, void (^touched)(uint8_t), void (^tab)(uint8_t), void (^edge)(uint8_t, CGFloat)) {
    bars = [[Bars alloc] initOver:over touched:touched tab:tab edge:edge];
}

void bars_show(NSData *json) {
    NSDictionary *o = [NSJSONSerialization JSONObjectWithData:json options:0 error:nil];
    if ([o isKindOfClass:NSDictionary.class]) [bars show:o];
}
