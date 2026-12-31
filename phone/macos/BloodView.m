#import "BloodView.h"
#import <QuartzCore/CAMetalLayer.h>
#import <QuartzCore/CADisplayLink.h>
#import "BloodApp.h"
#import "mac/ui_abi.h"

// HostEvent on the wire: points in sixteenths, time in monotonic ns. The same as in BloodViewController.m.
enum { Tick = 1, Resize, Move, Down, Up, Scroll, Key };
enum { Select = 256, App = 265 };
enum { WantsFrame = 1, WantsKeyboard = 2, Dragging = 16 };
// Bits 19-21 of a scroll: how a turn of the wheel stands. See WHEEL_BEGINS and COASTING in app.blood.
enum { Begins = 1u << 19, Coasts = 3u << 19 };

@class BloodView;

/// Holds the system's side of typing: letters from two keys, the pasteboard, undo. Blood paints the field itself.
@interface BloodInput : NSTextView
@end

@interface BloodElement : NSAccessibilityElement
@property(nonatomic) uint64_t node;
@property(nonatomic, weak) BloodView *view;
@end

@interface BloodView () <NSTextViewDelegate>
@property(nonatomic) UiMetal *renderer;
@property(nonatomic) uint64_t handle;
@property(nonatomic) CGSize size;
@property(nonatomic) CGFloat scale;
@property(nonatomic) BOOL inFlight, retry, wantsKeyboard, mirroring;
@property(nonatomic) uint64_t field, mirrored;
@property(nonatomic, copy) NSString *fieldText;
@property(nonatomic) NSRange fieldSelection;
@property(nonatomic) NSUInteger editorBytes;
@property(nonatomic) NSDictionary<NSNumber *, BloodElement *> *elements;
- (BOOL)send:(uint32_t)kind mods:(uint32_t)mods a:(int32_t)a b:(int32_t)b text:(NSData *)text;
@end

static __weak BloodView *the_view; // the one that is inside blood_ios_event
static BloodView *surface(uint64_t h) {
    BloodView *v = NSThread.isMainThread ? the_view : nil;
    return v && v.inFlight && v.handle == h ? v : nil;
}
static int32_t fixed(CGFloat x) { return (int32_t)lrint(x * 16); }

@implementation BloodInput
- (void)drawRect:(NSRect)r { (void)r; }
- (void)drawInsertionPointInRect:(NSRect)r color:(NSColor *)c turnedOn:(BOOL)on { (void)r; (void)c; (void)on; }
- (NSView *)hitTest:(NSPoint)p { (void)p; return nil; }
- (BOOL)isAccessibilityElement { return NO; }
- (void)scrollWheel:(NSEvent *)e { [self.superview scrollWheel:e]; }
@end

@implementation BloodElement
- (BOOL)accessibilityPerformPress {
    BloodView *v = self.view;
    if (![self.accessibilityRole isEqual:NSAccessibilityButtonRole] || !self.isAccessibilityEnabled || v.elements[@(_node)] != self) return NO;
    return [v send:UI_EV_A11Y_ACTION mods:UI_A11Y_ACT_PRESS a:(int32_t)_node b:(int32_t)(_node >> 32) text:nil];
}
@end

// What Blood calls while it handles an event

float blood_ui_measure_text(uint64_t h, const uint8_t *p, uint64_t n, float pt, uint64_t weight, const uint8_t *family, uint64_t len) {
    return ui_metal_measure_text(surface(h).renderer, p, n, pt, (uint32_t)weight, family, len);
}
uint64_t blood_ui_font_metrics(uint64_t h, float size_pt, uint64_t face, float *out, uint64_t cap) {
    BloodView *v = surface(h);
    float m[4] = { 0 };
    if (!v.renderer || !out || cap < 4 || face > UINT32_MAX || !ui_metal_font_metrics(v.renderer, size_pt, (uint32_t)face, m)) return 0;
    memcpy(out, m, sizeof m);
    return 4;
}
uint64_t blood_ui_font(uint64_t h, uint64_t face, const uint8_t *spec, uint64_t n, uint64_t weight) {
    BloodView *v = surface(h);
    return v.renderer && face <= UINT32_MAX ? ui_metal_register_face(v.renderer, (uint32_t)face, spec, n, (uint32_t)weight) : 0;
}
uint64_t blood_ui_image(uint64_t h, uint64_t id, const uint8_t *p, uint64_t n, uint64_t w, uint64_t ht) {
    BloodView *v = surface(h);
    if (!v.renderer || id > UINT32_MAX || w > UINT32_MAX || ht > UINT32_MAX) return 0;
    return ui_metal_upload_image(v.renderer, (uint32_t)id, p, n, (uint32_t)w, (uint32_t)ht);
}
uint64_t blood_ui_image_release(uint64_t h, uint64_t id) {
    BloodView *v = surface(h);
    if (!v.renderer || id > UINT32_MAX) return 0;
    ui_metal_release_image(v.renderer, (uint32_t)id);
    return 1;
}
uint64_t blood_ui_present_frame(uint64_t h, const QuadInst *q, uint64_t nq, const TriInst *tri, uint64_t nt,
    const IconRun *icons, uint64_t ni, const TextRun *runs, uint64_t nr, const uint8_t *bytes, uint64_t nb,
    const StrokeInst *lines, uint64_t nl, const ImageInst *images, uint64_t nm, const ClipRect *clips, uint64_t nc,
    uint64_t flags, uint64_t sidebar) {
    BloodView *v = surface(h);
    if (!v || sidebar || (nq | nt | ni | nr | nl | nm | nc) > UINT32_MAX) return 0;
    const bool offscreen = flags & UI_PRESENT_OFFSCREEN, sync = flags & UI_PRESENT_SYNC_TX;
    const uint64_t dropped = ui_metal_dropped_frames(v.renderer);
    const uint64_t us = ui_metal_render_frame(v.renderer, q, (uint32_t)nq, tri, (uint32_t)nt, icons, (uint32_t)ni,
        runs, (uint32_t)nr, bytes, nb, lines, (uint32_t)nl, images, (uint32_t)nm, clips, (uint32_t)nc,
        0, (sync ? UI_METAL_FRAME_SYNC : 0u) | (offscreen ? UI_METAL_FRAME_OFFSCREEN : 0u));
    if (sync) ui_metal_trace_sync_tx(v.renderer, 8u, false, 0);
    v.retry = ui_metal_dropped_frames(v.renderer) != dropped;
    return us;
}

static NSString *span(const uint8_t *p, uint64_t n, uint32_t start, uint32_t size) {
    if (!size || start > n || size > n - start) return nil;
    return [[NSString alloc] initWithBytes:p + start length:size encoding:NSUTF8StringEncoding];
}

uint64_t blood_ui_a11y_update(uint64_t h, const UiA11yNode *nodes, uint64_t count, const uint64_t *removed, uint64_t gone,
    const uint8_t *p, uint64_t n, uint64_t focus, uint64_t changed) {
    (void)removed; (void)gone; (void)focus; (void)changed;
    BloodView *v = surface(h);
    if (!v || count > UINT32_MAX || (count && !nodes) || (n && !p)) return 0;
    // A lone text field without a size: what the search field holds, for the system's side of it.
    if (count == 1 && nodes[0].role == UI_A11Y_ROLE_TEXT_FIELD && nodes[0].w == 0 && nodes[0].h == 0) {
        v.field = nodes[0].id;
        v.fieldText = span(p, n, nodes[0].value_at, nodes[0].value_len) ?: @"";
        const uint32_t lo = nodes[0].pos_in_set, hi = MAX(nodes[0].set_size, lo);
        v.fieldSelection = NSMakeRange(lo, hi - lo);
        return 1;
    }
    v.field = 0;
    v.fieldText = nil;
    NSMutableDictionary *next = [NSMutableDictionary dictionaryWithCapacity:count];
    NSMutableArray<BloodElement *> *ordered = [NSMutableArray arrayWithCapacity:count];
    for (uint64_t i = 0; i < count; i++) {
        const UiA11yNode *node = &nodes[i];
        BloodElement *e = v.elements[@(node->id)] ?: [BloodElement new];
        e.view = v;
        e.node = node->id;
        const BOOL button = node->role == UI_A11Y_ROLE_BUTTON || node->role == UI_A11Y_ROLE_SWITCH;
        e.accessibilityRole = button ? NSAccessibilityButtonRole : node->role == UI_A11Y_ROLE_TEXT_FIELD ? NSAccessibilityTextFieldRole : node->role == UI_A11Y_ROLE_HEADING ? @"AXHeading" : NSAccessibilityStaticTextRole;
        NSString *label = span(p, n, node->label_at, node->label_len);
        e.accessibilityLabel = label;
        e.accessibilityValue = button || node->role == UI_A11Y_ROLE_HEADING ? span(p, n, node->value_at, node->value_len) : label;
        e.accessibilityEnabled = !(node->flags & UI_A11Y_FLAG_DISABLED);
        e.accessibilitySelected = (node->flags & (UI_A11Y_FLAG_SELECTED | UI_A11Y_FLAG_CHECKED)) != 0;
        e.accessibilityParent = v;
        // The parent's space begins at the bottom.
        e.accessibilityFrameInParentSpace = NSMakeRect(node->x, v.size.height - node->y - node->h, node->w, node->h);
        next[@(node->id)] = e;
        // The words of a button are its name already.
        BOOL again = NO;
        if (node->role == UI_A11Y_ROLE_LABEL) for (NSInteger k = (NSInteger)ordered.count - 1; k >= 0 && !again; k--) {
            BloodElement *b = ordered[(NSUInteger)k];
            again = [b.accessibilityRole isEqual:NSAccessibilityButtonRole] && label && [b.accessibilityLabel containsString:label]
                && NSContainsRect(NSInsetRect(b.accessibilityFrameInParentSpace, -1, -1), e.accessibilityFrameInParentSpace);
        }
        if (!again) [ordered addObject:e];
    }
    v.elements = next;
    v.accessibilityChildren = ordered;
    return 1;
}
uint64_t blood_ui_a11y_announce(uint64_t h, const uint8_t *p, uint64_t n, uint64_t polite) {
    BloodView *v = surface(h);
    NSString *words = v && p && n <= UINT32_MAX ? span(p, n, 0, (uint32_t)n) : nil;
    if (!words) return 0;
    NSAccessibilityPostNotificationWithUserInfo(v.window, NSAccessibilityAnnouncementRequestedNotification, @{
        NSAccessibilityAnnouncementKey: words, NSAccessibilityPriorityKey: @(polite ? NSAccessibilityPriorityMedium : NSAccessibilityPriorityHigh) });
    return 1;
}
uint64_t blood_ui_set_ime_cursor(uint64_t h, const UiImeCursor *cursor, uint64_t count) {
    BloodView *v = surface(h);
    if (!v || count != 1 || !cursor) return 0;
    if (cursor->active) v.fieldSelection = NSMakeRange(cursor->sel_start, MAX(cursor->sel_end, cursor->sel_start) - cursor->sel_start);
    return 1;
}
// 0: Blood measures the places in a field by itself, with blood_ui_measure_text.
uint64_t blood_ui_field_offsets(uint64_t h, const uint8_t *text, uint64_t len, float size, uint64_t face,
                                const uint64_t *bytes, uint64_t count, float *out, uint64_t cap) {
    (void)h; (void)text; (void)len; (void)size; (void)face; (void)bytes; (void)count; (void)out; (void)cap;
    return 0;
}

uint64_t blood_ui_toggle_fullscreen(uint64_t h) { (void)h; return 0; }

@implementation BloodView {
    CADisplayLink *_link;
    BloodInput *_input;
    NSMutableArray<NSArray *> *_posted;
    BOOL _begun; // a turn of the wheel is under way
    double _turned;
    unsigned _rest; // turns without a wish for a new picture
}

- (instancetype)initWithFrame:(NSRect)r {
    if (!(self = [super initWithFrame:r])) return nil;
    self.wantsLayer = YES;
    self.layerContentsRedrawPolicy = NSViewLayerContentsRedrawNever;
    _posted = [NSMutableArray array];
    _input = [[BloodInput alloc] initWithFrame:NSMakeRect(0, 0, 1, 1)];
    _input.richText = _input.automaticSpellingCorrectionEnabled = _input.continuousSpellCheckingEnabled = NO;
    _input.automaticQuoteSubstitutionEnabled = _input.automaticDashSubstitutionEnabled = _input.automaticTextReplacementEnabled = NO;
    _input.automaticTextCompletionEnabled = NO;
    _input.allowsUndo = YES;
    _input.drawsBackground = NO;
    _input.delegate = self;
    [self addSubview:_input];
    return self;
}
- (CALayer *)makeBackingLayer { CAMetalLayer *l = [CAMetalLayer layer]; l.opaque = NO; return l; }
- (BOOL)isFlipped { return YES; }
- (BOOL)acceptsFirstResponder { return YES; }
- (BOOL)acceptsFirstMouse:(NSEvent *)e { (void)e; return YES; }
- (BOOL)isAccessibilityElement { return NO; }
- (BOOL)typing { return _wantsKeyboard; }
- (void)dealloc {
    if (_handle) blood_ios_close(_handle);
    if (_renderer) ui_metal_destroy(_renderer);
}

- (void)viewDidMoveToWindow {
    [super viewDidMoveToWindow];
    [_link invalidate];
    _link = nil;
    if (!self.window) return;
    _link = [self displayLinkWithTarget:self selector:@selector(tick:)];
    [_link addToRunLoop:NSRunLoop.mainRunLoop forMode:NSRunLoopCommonModes];
    [self fit];
}
- (void)setFrameSize:(NSSize)s { [super setFrameSize:s]; [self fit]; }
- (void)viewDidChangeBackingProperties { [super viewDidChangeBackingProperties]; [self fit]; }

- (void)fit {
    const CGSize size = CGSizeMake(floor(self.bounds.size.width), floor(self.bounds.size.height));
    const CGFloat scale = self.window.backingScaleFactor;
    if (!self.window || size.width < 1 || size.height < 1 || scale <= 0) return;
    if (_renderer && CGSizeEqualToSize(_size, size) && _scale == scale) return;
    if (!_handle && !(_handle = blood_ios_open(NULL, 0))) { NSLog(@"Cannot open the screen: %s", blood_last_trap_msg()); return; }
    if (!_renderer) {
        _renderer = ui_metal_create((__bridge void *)self.layer, size.width, size.height, scale, false);
        if (!_renderer) { NSLog(@"Cannot start Metal"); return; }
    } else ui_metal_resize(_renderer, size.width, size.height, scale);
    _size = size;
    _scale = scale;
    [self send:Resize mods:0 a:fixed(size.width) b:fixed(size.height) text:nil];
    [self flush];
}

- (void)tick:(CADisplayLink *)link {
    (void)link;
    [self send:_retry ? Resize : Tick mods:0 a:fixed(_size.width) b:fixed(_size.height) text:nil];
}

- (BOOL)send:(uint32_t)kind mods:(uint32_t)mods a:(int32_t)a b:(int32_t)b text:(NSData *)text {
    if (!_renderer || !_handle || _inFlight || !NSThread.isMainThread) return NO;
    _inFlight = YES;
    the_view = self;
    const uint32_t wants = blood_ios_event(_handle, kind, mods, a, b, (uint64_t)(CACurrentMediaTime() * 1e9),
        NSWorkspace.sharedWorkspace.accessibilityDisplayShouldReduceMotion, text.bytes, text.length);
    the_view = nil;
    _inFlight = NO;
    if (blood_last_trap_code()) { NSLog(@"Blood stopped: %s", blood_last_trap_msg()); _link.paused = YES; return NO; }
    // One more turn after the last picture: only then does the answer say that the search field was chosen in it.
    if (_retry || (wants & WantsFrame)) _rest = 0;
    else if (kind == Tick) _rest++;
    _link.paused = _rest > 1;
    _editorBytes = wants >> 8;
    _wantsKeyboard = (wants & WantsKeyboard) != 0;
    [self syncTyping:kind == UI_EV_COMMIT || kind == UI_EV_PREEDIT];
    return YES;
}

- (void)postEvent:(int32_t)code data:(NSData *)data {
    [_posted addObject:@[ @(code), data ?: NSData.data ]];
    [self flush];
}
- (void)flush {
    while (_posted.count && !_inFlight) {
        NSArray *next = _posted.firstObject;
        if (![self send:App mods:0 a:[next[0] intValue] b:0 text:next[1]]) return;
        [_posted removeObjectAtIndex:0];
    }
}

// The mouse

- (void)updateTrackingAreas {
    [super updateTrackingAreas];
    for (NSTrackingArea *a in self.trackingAreas) [self removeTrackingArea:a];
    [self addTrackingArea:[[NSTrackingArea alloc] initWithRect:NSZeroRect
        options:NSTrackingMouseMoved | NSTrackingMouseEnteredAndExited | NSTrackingActiveInKeyWindow | NSTrackingInVisibleRect owner:self userInfo:nil]];
}
- (void)point:(uint32_t)kind event:(NSEvent *)e {
    const NSPoint p = [self convertPoint:e.locationInWindow fromView:nil];
    [self send:kind mods:0 a:fixed(p.x) b:fixed(p.y) text:nil];
}
- (void)mouseMoved:(NSEvent *)e { [self point:Move event:e]; }
- (void)mouseDragged:(NSEvent *)e { [self point:Move event:e]; }
- (void)mouseExited:(NSEvent *)e { (void)e; [self send:Move mods:0 a:-16 b:-16 text:nil]; }
- (void)mouseDown:(NSEvent *)e { [self point:Move event:e]; [self point:Down event:e]; }
- (void)mouseUp:(NSEvent *)e {
    [self point:Up event:e];
    [NSObject cancelPreviousPerformRequestsWithTarget:self selector:@selector(single) object:nil];
    if (e.clickCount != 1 && e.clickCount != 2) return;
    NSPoint p = [self convertPoint:e.locationInWindow fromView:nil];
    p.y = _size.height - p.y; // as the elements count
    for (BloodElement *b in _elements.allValues)
        if ([b.accessibilityRole isEqual:NSAccessibilityButtonRole] && NSPointInRect(p, b.accessibilityFrameInParentSpace) && b.accessibilityFrameInParentSpace.size.height < _size.height / 2) return;
    if (e.clickCount == 1) [self performSelector:@selector(single) withObject:nil afterDelay:NSEvent.doubleClickInterval];
    else if (self.onDouble) self.onDouble();
}
- (void)single { if (self.onSingle) self.onSingle(); }
/// Clicks into the search field, if this page has one.
- (BOOL)pressField {
    for (BloodElement *b in _elements.allValues) if ([b.accessibilityRole isEqual:NSAccessibilityTextFieldRole]) {
        const NSRect r = b.accessibilityFrameInParentSpace;
        const int32_t x = fixed(NSMidX(r)), y = fixed(_size.height - NSMidY(r));
        [self send:Move mods:0 a:x b:y text:nil];
        [self send:Down mods:0 a:x b:y text:nil];
        return [self send:Up mods:0 a:x b:y text:nil];
    }
    return NO;
}

- (void)scrollWheel:(NSEvent *)e {
    const BOOL fine = e.hasPreciseScrollingDeltas;
    // A wheel counts lines; with Shift the system turns it sideways by itself.
    const double step = fine ? 1 : 40, dx = e.scrollingDeltaX * step, dy = e.scrollingDeltaY * step;
    const BOOL coasts = e.momentumPhase != NSEventPhaseNone;
    // The app takes what lies under the pointer when a turn begins. A wheel has no beginning: a rest of a quarter second is one.
    const BOOL begins = fine && e.phase != NSEventPhaseNone ? e.phase == NSEventPhaseBegan || e.phase == NSEventPhaseMayBegin
        : !coasts && CACurrentMediaTime() - _turned > 0.25;
    if (begins) {
        if (e.window) [self point:Move event:e]; // one made for measuring has none
        _begun = YES;
    }
    _turned = CACurrentMediaTime();
    if (dx == 0 && dy == 0) return;
    if (_begun) {
        _begun = NO;
        // The first report only chooses the way, so it has to be long enough, and it is given again below.
        const double far = MAX(fabs(dx), fabs(dy)), more = MAX(1, 12 / far);
        [self send:Scroll mods:Begins a:fixed(dx * more) b:fixed(dy * more) text:nil];
    }
    [self send:Scroll mods:coasts ? Coasts : 0 a:fixed(dx) b:fixed(dy) text:nil];
}

// Typing

- (NSRange)caret { return _input.selectedRange; }

/// Gives the search field's text and caret to the system's side. The same rules as `mirror` on the iPhone.
- (void)mirror:(BOOL)edited {
    if (!_fieldText) return;
    const BOOL other = _mirrored != _field;
    if (!other && _input.hasMarkedText) return;
    NSString *now = _input.string;
    NSRange at = _fieldSelection;
    if (edited && !other) {
        at = self.caret;
        if (![now isEqualToString:_fieldText]) {
            const NSUInteger tail = now.length >= NSMaxRange(at) ? now.length - NSMaxRange(at) : 0;
            at = NSMakeRange(_fieldText.length > tail ? _fieldText.length - tail : 0, 0);
        }
    }
    if (other || ![now isEqualToString:_fieldText]) { _input.string = _fieldText; [_input.undoManager removeAllActions]; }
    _mirrored = _field;
    const NSUInteger n = _fieldText.length, from = MIN(at.location, n), to = MIN(NSMaxRange(at), n);
    const NSRange want = NSMakeRange(from, to - from);
    if (!NSEqualRanges(want, self.caret)) _input.selectedRange = want;
}
- (void)syncTyping:(BOOL)edited {
    const BOOL mine = self.window.firstResponder == _input;
    if (!_wantsKeyboard && !mine && !_mirrored) return;
    _mirroring = YES;
    if (_wantsKeyboard) {
        [self mirror:edited && mine];
        if (!mine && [self.window makeFirstResponder:_input]) [self mirror:NO];
    } else {
        if (mine) [self.window makeFirstResponder:self];
        _input.string = @"";
        _mirrored = 0;
    }
    _mirroring = NO;
}
- (void)textDidChange:(NSNotification *)x {
    (void)x;
    if (_mirroring || !_wantsKeyboard) return;
    const NSRange at = self.caret;
    [self send:_input.hasMarkedText ? UI_EV_PREEDIT : UI_EV_COMMIT mods:0 a:(int32_t)at.location b:(int32_t)NSMaxRange(at)
          text:[_input.string dataUsingEncoding:NSUTF8StringEncoding]];
}
- (void)textViewDidChangeSelection:(NSNotification *)x {
    (void)x;
    if (_mirroring || _inFlight || !_wantsKeyboard || _mirrored != _field || !_fieldText || _input.hasMarkedText) return;
    if (![_input.string isEqualToString:_fieldText] || NSEqualRanges(self.caret, _fieldSelection)) return;
    _fieldSelection = self.caret;
    [self send:Select mods:0 a:(int32_t)_fieldSelection.location b:(int32_t)NSMaxRange(_fieldSelection) text:nil];
}
- (BOOL)textView:(NSTextView *)t shouldChangeTextInRange:(NSRange)r replacementString:(NSString *)with {
    if (!with || _mirroring) return YES;
    if (NSMaxRange(r) > t.string.length || [with rangeOfCharacterFromSet:NSCharacterSet.newlineCharacterSet].location != NSNotFound) return NO;
    NSString *then = [t.string stringByReplacingCharactersInRange:r withString:with];
    const NSUInteger was = [t.string lengthOfBytesUsingEncoding:NSUTF8StringEncoding], now = [then lengthOfBytesUsingEncoding:NSUTF8StringEncoding];
    return now <= _editorBytes || now < was;
}
- (BOOL)textView:(NSTextView *)t doCommandBySelector:(SEL)what {
    (void)t;
    const int key = what == @selector(insertNewline:) ? UI_KEY_ENTER : what == @selector(cancelOperation:) ? UI_KEY_ESCAPE : what == @selector(insertTab:) ? UI_KEY_TAB : 0;
    if (!key) return NO;
    if (key == UI_KEY_ESCAPE && self.onKey && self.onKey(NSApp.currentEvent)) return YES;
    [self send:Key mods:0 a:key b:0 text:nil];
    return YES;
}
- (void)keyDown:(NSEvent *)e {
    if (self.onKey && self.onKey(e)) return;
    const unichar c = e.charactersIgnoringModifiers.length ? [e.charactersIgnoringModifiers characterAtIndex:0] : 0;
    const int key = c == 27 ? UI_KEY_ESCAPE : c == '\t' || c == NSBackTabCharacter ? UI_KEY_TAB : c == '\r' || c == NSEnterCharacter ? UI_KEY_ENTER : 0;
    if (key) [self send:Key mods:e.modifierFlags & NSEventModifierFlagShift ? 2 : 0 a:key b:0 text:nil];
    else [super keyDown:e];
}
@end
