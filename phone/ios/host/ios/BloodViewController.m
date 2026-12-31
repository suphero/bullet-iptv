#import "BloodViewController.h"
#include "../fling.h"
#import "BloodApp.h"
#import "../mac/ui_abi.h"
#import <QuartzCore/CAMetalLayer.h>
#include <math.h>

// HostEvent on the wire: points in sixteenths, time in monotonic ns.
enum { Tick = 1, Resize, Move, Down, Up, Scroll, Key };
// ui.ios.EV_SELECT: UTF-16 selection ends in a and b.
enum { Select = 256 };
// ui_host_abi.h: the phase of a drag in mods; 5 is its end.
enum { DragEnded = 5u << 16 };
// Internal EV_RESIZE mods bit matching ui.ios.RESIZE_KEEP_TOUCH in surface.blood.
enum { ResizeKeepTouch = 1u << 24 };
// Bit 3 (8) is reserved for host key-handled replies.
enum { WantsFrame = 1, WantsKeyboard = 2, Snapshot = 4, Dragging = 16 };

@class BloodElement;

@interface BloodSurface : UIView <UITextFieldDelegate>
@property(nonatomic) uint64_t handle;
@property(nonatomic) uint64_t field, mirrored;
@property(nonatomic, copy) NSString *fieldText;
@property(nonatomic) NSRange fieldSelection;
@property(nonatomic) UiMetal *renderer;
@property(nonatomic) NSURL *snapshotURL;
@property(nonatomic) CADisplayLink *link;
@property(nonatomic) UITextField *input;
@property(nonatomic) NSUInteger editorBytes;
@property(nonatomic) NSDictionary<NSNumber *, UIAccessibilityElement *> *elements;
/// Also those that are not read by themselves, in the page's order.
@property(nonatomic) NSArray *everything;
@property(nonatomic, weak) BloodElement *inputElement;
@property(nonatomic, weak) UITouch *finger;
@property(nonatomic) CGPoint origin, previous;
@property(nonatomic) BOOL sideways;
@property(nonatomic) double pull; // points past the end of the page, by the finger
@property(nonatomic) double flingVelocity, flingRest, flingTime; // pt/s, unsent points, last frame
@property(nonatomic) BOOL dragging, controlDrag, wantsKeyboard, wantsFrame, mirroring, suspended, retry, inFlight;
@property(nonatomic) BOOL pendingResize, flushingResize;
@property(nonatomic) NSMutableArray<NSArray *> *posted;
@property(nonatomic) CGSize size, pendingSize;
@property(nonatomic) CGFloat scale, pendingScale, pendingZoom;
- (BOOL)send:(uint32_t)kind mods:(uint32_t)mods a:(int32_t)a b:(int32_t)b text:(NSData *)text;
- (BOOL)send:(uint32_t)kind mods:(uint32_t)mods a:(int32_t)a b:(int32_t)b
        text:(NSData *)text atNs:(uint64_t)nowNs;
- (void)clearActiveTextInputResponder;
- (void)syncActiveTextInputResponder;
@end

@interface BloodElement : UIAccessibilityElement
@property(nonatomic) uint64_t node;
@property(nonatomic) uint8_t role;
@property(nonatomic) BOOL readOnly;
@end

static UIAccessibilityTraits a11yTraitsForNode(const UiA11yNode *node) {
    UIAccessibilityTraits traits = UIAccessibilityTraitStaticText;
    if (node->role == UI_A11Y_ROLE_BUTTON || node->role == UI_A11Y_ROLE_SWITCH) {
        traits = UIAccessibilityTraitButton;
        if (node->role == UI_A11Y_ROLE_SWITCH) {
            if (@available(iOS 17.0, *)) {
                traits |= UIAccessibilityTraitToggleButton;
            }
        }
    } else if (node->role == UI_A11Y_ROLE_TEXT_FIELD && !(node->flags & UI_A11Y_FLAG_READ_ONLY)) {
        // Public UIKit defines no text-field trait; clear StaticText (leaving 0,
        // matching UIAccessibilityTraitNone) for editable fields only.
        traits &= ~UIAccessibilityTraitStaticText;
    }
    if (node->role == UI_A11Y_ROLE_HEADING) traits |= UIAccessibilityTraitHeader;
    if (node->flags & UI_A11Y_FLAG_DISABLED) traits |= UIAccessibilityTraitNotEnabled;
    if (node->flags & (UI_A11Y_FLAG_SELECTED | UI_A11Y_FLAG_CHECKED)) traits |= UIAccessibilityTraitSelected;
    return traits;
}

static void setTextInputResponder(BloodElement *e, UITextField *input) {
#if defined(__IPHONE_OS_VERSION_MAX_ALLOWED) && __IPHONE_OS_VERSION_MAX_ALLOWED >= 180100
    if (@available(iOS 18.1, *)) {
        e.accessibilityTextInputResponder = input;
    }
#else
    (void)e;
    (void)input;
#endif
}

@implementation BloodElement
- (BOOL)accessibilityActivate {
    if (self.accessibilityTraits & UIAccessibilityTraitNotEnabled) return NO;
    uint32_t action = 0;
    if (self.accessibilityTraits & UIAccessibilityTraitButton) {
        action = UI_A11Y_ACT_PRESS;
    } else if (_role == UI_A11Y_ROLE_TEXT_FIELD && !_readOnly) {
        action = UI_A11Y_ACT_FOCUS;
    } else {
        return NO;
    }
    BloodSurface *surface = self.accessibilityContainer;
    if (surface.elements[@(_node)] != self) return NO;
    return [surface send:UI_EV_A11Y_ACTION mods:action
                       a:(int32_t)_node b:(int32_t)(_node >> 32) text:nil];
}
@end

// Active synchronous borrows keyed by Blood handle (main thread only).
// Never interpret a Blood integer as a native pointer.
static NSMapTable<NSNumber *, BloodSurface *> *activeSurfaces(void) {
    static NSMapTable<NSNumber *, BloodSurface *> *table;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        table = [NSMapTable strongToWeakObjectsMapTable];
    });
    return table;
}

static BloodSurface *surface(uint64_t h) {
    if (!h || !NSThread.isMainThread) return nil;
    BloodSurface *s = [activeSurfaces() objectForKey:@(h)];
    return s && s.inFlight && s.handle == h ? s : nil;
}

float blood_ui_measure_text(uint64_t h, const uint8_t *p, uint64_t n, float pt, uint64_t weight,
                            const uint8_t *family, uint64_t len) {
    return ui_metal_measure_text(surface(h).renderer, p, n, pt, (uint32_t)weight, family, len);
}

uint64_t blood_ui_font_metrics(uint64_t h, float size_pt, uint64_t face, float *out, uint64_t out_cap) {
    BloodSurface *s = surface(h);
    if (!s || !s.renderer || !out || out_cap < 4u || face > UINT32_MAX) return 0;
    float m[4] = { 0 };
    if (!ui_metal_font_metrics(s.renderer, size_pt, (uint32_t)face, m)) return 0;
    memcpy(out, m, sizeof m);
    return 4;
}

// The app's own letters and pictures.
uint64_t blood_ui_font(uint64_t h, uint64_t face, const uint8_t *spec, uint64_t n, uint64_t weight) {
    BloodSurface *s = surface(h);
    if (!s || !s.renderer || face > UINT32_MAX) return 0;
    return ui_metal_register_face(s.renderer, (uint32_t)face, spec, n, (uint32_t)weight);
}
uint64_t blood_ui_image(uint64_t h, uint64_t id, const uint8_t *p, uint64_t n, uint64_t w, uint64_t ht) {
    BloodSurface *s = surface(h);
    if (!s || !s.renderer || id > UINT32_MAX || w > UINT32_MAX || ht > UINT32_MAX) return 0;
    return ui_metal_upload_image(s.renderer, (uint32_t)id, p, n, (uint32_t)w, (uint32_t)ht);
}
uint64_t blood_ui_image_release(uint64_t h, uint64_t id) {
    BloodSurface *s = surface(h);
    if (!s || !s.renderer || id > UINT32_MAX) return 0;
    ui_metal_release_image(s.renderer, (uint32_t)id);
    return 1;
}

// Return 0 so pkg/ui/field/offsets.blood falls back to bidi_offsets over blood_ui_measure_text.
uint64_t blood_ui_field_offsets(uint64_t host, const uint8_t *text_ptr, uint64_t text_len,
                                float size_pt, uint64_t face, const uint64_t *bytes_ptr,
                                uint64_t bytes_len, float *out_ptr, uint64_t out_len) {
    (void)host; (void)text_ptr; (void)text_len; (void)size_pt; (void)face;
    (void)bytes_ptr; (void)bytes_len; (void)out_ptr; (void)out_len;
    return 0;
}

uint64_t blood_ui_toggle_fullscreen(uint64_t h) { (void)h; return 0; }

uint64_t blood_ui_present_frame(uint64_t h, const QuadInst *q, uint64_t nq, const TriInst *tri, uint64_t nt,
    const IconRun *icons, uint64_t ni, const TextRun *runs, uint64_t nr, const uint8_t *bytes, uint64_t nb,
    const StrokeInst *lines, uint64_t nl, const ImageInst *images, uint64_t nm, const ClipRect *clips, uint64_t nc,
    uint64_t flags, uint64_t sidebar) {
    BloodSurface *s = surface(h);
    // Accept known PresentArgs.flags bits: active (0x1), frame kind (0x6), offscreen (0x8), sync tx (0x10).
    const uint64_t known_flags = 1uLL | 6uLL | (uint64_t)UI_PRESENT_OFFSCREEN | (uint64_t)UI_PRESENT_SYNC_TX;
    if (!s || (flags & ~known_flags) != 0uLL || sidebar || (nq | nt | ni | nr | nl | nc) > UINT32_MAX) return 0;
    bool offscreen = (flags & UI_PRESENT_OFFSCREEN) != 0uLL;
    bool sync_tx = ((flags & UI_PRESENT_SYNC_TX) != 0uLL) && [NSThread isMainThread];
    (void)nm; // images are uploaded above
    // Extend a solid root behind the safe area, using the same linear sRGB as Metal.
    if (!offscreen && nq && q[0].fill[3] == 1 &&
        s.size.width > 0 && s.size.height > 0 &&
        q[0].rect[2] >= s.size.width && q[0].rect[3] >= s.size.height) {
        CGColorSpaceRef space = CGColorSpaceCreateWithName(kCGColorSpaceLinearSRGB);
        CGFloat rgba[] = {q[0].fill[0], q[0].fill[1], q[0].fill[2], 1};
        CGColorRef color = CGColorCreate(space, rgba);
        s.superview.backgroundColor = [UIColor colorWithCGColor:color];
        CGColorRelease(color);
        CGColorSpaceRelease(space);
    } else if (!offscreen) {
        s.superview.backgroundColor = UIColor.clearColor; // a video lies under a screen without a solid root
    }
    uint64_t dropped = ui_metal_dropped_frames(s.renderer);
    uint64_t us = ui_metal_render_frame(s.renderer, q, (uint32_t)nq, tri, (uint32_t)nt, icons, (uint32_t)ni,
        runs, (uint32_t)nr, bytes, nb, lines, (uint32_t)nl, images, (uint32_t)nm, clips, (uint32_t)nc,
        0, (sync_tx ? UI_METAL_FRAME_SYNC : 0u) | (offscreen ? UI_METAL_FRAME_OFFSCREEN : 0u));
    if (sync_tx) ui_metal_trace_sync_tx(s.renderer, 8u, false, 0uLL);
    s.retry = ui_metal_dropped_frames(s.renderer) != dropped;
    return us;
}

static NSString *span(const uint8_t *p, uint64_t n, uint32_t start, uint32_t size) {
    if (!size || start > n || size > n - start) return nil;
    return [[NSString alloc] initWithBytes:p + start length:size encoding:NSUTF8StringEncoding];
}

uint64_t blood_ui_a11y_update(uint64_t h, const UiA11yNode *nodes, uint64_t count,
    const uint64_t *removed, uint64_t removedCount, const uint8_t *p, uint64_t n, uint64_t focus, uint64_t focusChanged) {
    (void)removed; (void)focus; (void)focusChanged;
    BloodSurface *s = surface(h);
    // ui.ios.Surface.frame submits the full clipped visible() snapshot, so removed IDs are already absent from nodes.
    if (!s || count > UINT32_MAX || (count && !nodes) || (removedCount && !removed) || (n && !p)) return 0;
    // Focused single-line editor sync: a lone zero-area TextField pushed after visible(), never exposed to VoiceOver.
    BOOL editor = count == 1 && nodes[0].role == UI_A11Y_ROLE_TEXT_FIELD && nodes[0].w == 0.0f && nodes[0].h == 0.0f;
    if (editor) {
        s.field = nodes[0].id;
        s.fieldText = nodes[0].value_len ? (span(p, n, nodes[0].value_at, nodes[0].value_len) ?: @"") : @"";
        uint32_t lo = nodes[0].pos_in_set;
        uint32_t hi = nodes[0].set_size >= lo ? nodes[0].set_size : lo;
        s.fieldSelection = NSMakeRange(lo, hi - lo);
        return 1;
    }
    s.field = 0;
    s.fieldText = nil;
    s.fieldSelection = NSMakeRange(0, 0);
    NSArray *prevOrdered = s.everything;
    NSMutableArray *all = [NSMutableArray arrayWithCapacity:(NSUInteger)count];
    BOOL layoutChanged = (prevOrdered == nil && count > 0) || (prevOrdered.count != count);
    NSMutableArray *ordered = [NSMutableArray arrayWithCapacity:(NSUInteger)count];
    NSMutableDictionary *next = [NSMutableDictionary dictionaryWithCapacity:(NSUInteger)count];
    for (uint64_t i = 0; i < count; i++) {
        const UiA11yNode *node = &nodes[i];
        NSNumber *key = @(node->id);
        BloodElement *existing = (BloodElement *)s.elements[key];
        BloodElement *e = existing ?: [[BloodElement alloc] initWithAccessibilityContainer:s];
        CGRect frame = CGRectMake(node->x * blood_zoom, node->y * blood_zoom, node->w * blood_zoom, node->h * blood_zoom);
        if (!layoutChanged && (!existing || prevOrdered[(NSUInteger)i] != e ||
            !CGRectEqualToRect(e.accessibilityFrameInContainerSpace, frame))) {
            layoutChanged = YES;
        }
        e.node = node->id;
        e.role = node->role;
        e.readOnly = (node->flags & UI_A11Y_FLAG_READ_ONLY) != 0;
        e.accessibilityLabel = span(p, n, node->label_at, node->label_len);
        e.accessibilityValue = span(p, n, node->value_at, node->value_len);
        e.accessibilityTraits = a11yTraitsForNode(node);
        e.accessibilityFrameInContainerSpace = frame;
        next[key] = e;
        [all addObject:e];
        // The words of a button are its name already: read once, not twice. A button comes before what is in it.
        BOOL again = NO;
        if (node->role == UI_A11Y_ROLE_LABEL) for (NSInteger k = (NSInteger)ordered.count - 1; k >= 0 && !again; k--) {
            BloodElement *b = ordered[(NSUInteger)k];
            again = (b.accessibilityTraits & UIAccessibilityTraitButton) && CGRectContainsRect(CGRectInset(b.accessibilityFrameInContainerSpace, -1, -1), frame)
                && [b.accessibilityLabel containsString:e.accessibilityLabel];
        }
        if (!again) [ordered addObject:e];
    }
    s.elements = next;
    s.everything = all;
    s.accessibilityElements = ordered;
    if (layoutChanged) {
        UIAccessibilityPostNotification(UIAccessibilityLayoutChangedNotification, nil);
    }
    return 1;
}

uint64_t blood_ui_a11y_announce(uint64_t h, const uint8_t *p, uint64_t n, uint64_t polite) {
    BloodSurface *s = surface(h);
    if (!s || !p || !n || n > UINT32_MAX) return 0;
    NSString *msg = span(p, n, 0, (uint32_t)n);
    if (!msg.length) return 0;
    NSAttributedString *attr = [[NSAttributedString alloc]
        initWithString:msg
            attributes:@{UIAccessibilitySpeechAttributeQueueAnnouncement: @(polite != 0)}];
    UIAccessibilityPostNotification(UIAccessibilityAnnouncementNotification, attr);
    return 1;
}

uint64_t blood_ui_set_ime_cursor(uint64_t h, const UiImeCursor *cursor, uint64_t count) {
    BloodSurface *s = surface(h);
    if (!s || count != 1 || !cursor) return 0;
    if (cursor->active) {
        uint32_t lo = cursor->sel_start;
        uint32_t hi = cursor->sel_end >= lo ? cursor->sel_end : lo;
        s.fieldSelection = NSMakeRange(lo, hi - lo);
    }
    return 1;
}

CGFloat blood_zoom = 1;
extern float app_zoom(uint32_t percent, float side);
extern float app_past(uint64_t handle);
extern bool app_behind(int32_t code); // whether this app event is wanted also behind a locked screen
static CGPoint paged(CGPoint p) { return CGPointMake(p.x / blood_zoom, p.y / blood_zoom); }
static int32_t fixed(CGFloat x) {
    if (!isfinite(x)) return 0;
    double scaled = (double)x * 16.0;
    if (scaled >= (double)INT32_MAX) return INT32_MAX;
    if (scaled <= (double)INT32_MIN) return INT32_MIN;
    return (int32_t)lrint(scaled);
}

static BOOL validSurfaceGeometry(CGSize size, CGFloat scale) {
    return isfinite(size.width) && isfinite(size.height) &&
           size.width >= 1 && size.height >= 1 &&
           size.width <= (CGFloat)UINT32_MAX && size.height <= (CGFloat)UINT32_MAX &&
           isfinite((float)scale) && (float)scale > 0.0f;
}

@implementation BloodSurface
+ (Class)layerClass { return CAMetalLayer.class; }
- (BOOL)canBecomeFirstResponder { return YES; }

- (instancetype)initWithFrame:(CGRect)frame {
    if (!(self = [super initWithFrame:frame])) return nil;
    // Only the system input session lives here. Blood paints the entire field.
    _input = [[UITextField alloc] initWithFrame:CGRectZero];
    _input.autocorrectionType = UITextAutocorrectionTypeNo;
    _input.isAccessibilityElement = NO;
    _input.autocapitalizationType = UITextAutocapitalizationTypeNone; // search field
    _input.returnKeyType = UIReturnKeyDone;
    _input.delegate = self;
    [self addSubview:_input];
    [self addGestureRecognizer:[[UIHoverGestureRecognizer alloc] initWithTarget:self action:@selector(hover:)]];
    NSNotificationCenter *nc = NSNotificationCenter.defaultCenter;
    [nc addObserver:self selector:@selector(edited:) name:UITextFieldTextDidChangeNotification object:_input];
    [nc addObserver:self selector:@selector(setNeedsLayout) name:UIContentSizeCategoryDidChangeNotification object:nil];
    [nc addObserver:self selector:@selector(suspend:) name:UIApplicationWillResignActiveNotification object:nil];
    [nc addObserver:self selector:@selector(resume:) name:UIApplicationDidBecomeActiveNotification object:nil];
    return self;
}

- (void)didMoveToWindow {
    [super didMoveToWindow];
    [_link invalidate];
    _link = nil;
    if (!self.window) {
        [self clearActiveTextInputResponder];
        [self suspend:nil];
        return;
    }
    _link = [CADisplayLink displayLinkWithTarget:self selector:@selector(tick:)];
    _link.paused = YES;
    [_link addToRunLoop:NSRunLoop.mainRunLoop forMode:NSRunLoopCommonModes];
    [self resume:nil];
}

- (void)dealloc {
    [self clearActiveTextInputResponder];
    if (_handle) blood_ios_close(_handle);
    if (_renderer) ui_metal_destroy(_renderer);
}

- (void)updateLinkPaused {
    _link.paused = _suspended ||
        (!_retry && !_pendingResize && !_wantsFrame && _flingVelocity == 0);
}

- (void)suspend:(NSNotification *)notification {
    (void)notification;
    [self letGo:0];
    _finger = nil;
    _controlDrag = NO;
    _dragging = NO;
    [self postEvent:7 data:nil]; // save the query and the place
    _pendingResize = NO;
    _retry = NO;
    _wantsFrame = NO;
    _suspended = YES;
    _flingVelocity = 0;
    _link.paused = YES;
}

- (void)resume:(NSNotification *)notification {
    (void)notification;
    _suspended = NO;
    _size = CGSizeZero;
    [self setNeedsLayout];
}

- (void)applyResize:(CGSize)size scale:(CGFloat)scale zoom:(CGFloat)zoom {
    _pendingResize = NO;
    if (_suspended || !self.window || !validSurfaceGeometry(size, scale)) {
        [self updateLinkPaused];
        return;
    }
    const BOOL grown = zoom != blood_zoom;
    [self letGo:0];
    if (grown) { // the finger's places were measured with the other size of letters
        _finger = nil;
        _controlDrag = NO;
        _dragging = NO;
    }
    if (!_handle) {
        NSData *data = [NSData dataWithContentsOfURL:_snapshotURL];
        _handle = blood_ios_open(data.bytes, data.length);
        if (!_handle) { NSLog(@"Cannot open Blood snapshot: %s", blood_last_trap_msg()); return; }
    }
    BOOL wasFlushing = _flushingResize;
    _flushingResize = YES;
    BOOL changed = !CGSizeEqualToSize(_size, size) || _scale != scale;
    if (_renderer && !changed) {
        _flushingResize = wasFlushing;
        [self updateLinkPaused];
        return;
    }
    if (!_renderer) {
        _renderer = ui_metal_create((__bridge void *)self.layer, size.width, size.height, scale,
                                    false);
        if (!_renderer) {
            NSLog(@"Cannot initialize Metal");
            _flushingResize = wasFlushing;
            return;
        }
    } else {
        ui_metal_resize(_renderer, size.width, size.height, scale);
    }
    _size = size;
    _scale = scale;
    blood_zoom = zoom;
    if (grown) dispatch_async(dispatch_get_main_queue(), ^{
        UIResponder *r = self.nextResponder;
        if ([r isKindOfClass:BloodViewController.class] && ((BloodViewController *)r).edgesChanged) ((BloodViewController *)r).edgesChanged();
    });
    uint32_t mods = _finger ? ResizeKeepTouch : 0;
    if (![self send:Resize mods:mods a:fixed(size.width) b:fixed(size.height) text:nil] &&
        !_suspended && !blood_last_trap_code()) {
        _retry = YES;
    }
    _flushingResize = wasFlushing;
    if (_pendingResize && _handle && _renderer &&
        CGSizeEqualToSize(_size, _pendingSize) && _scale == _pendingScale) {
        _pendingResize = NO;
    }
    if (!wasFlushing) [self updateLinkPaused];
    [self flushPosted];
}

- (void)flushPendingResize {
    if (!_pendingResize || _inFlight || _suspended) return;
    [self applyResize:_pendingSize scale:_pendingScale zoom:_pendingZoom];
}

- (void)layoutSubviews {
    [super layoutSubviews];
    CGSize size = CGSizeMake(floor(self.bounds.size.width), floor(self.bounds.size.height));
    CGFloat zoom = 1;
    if (self.window && size.width >= 1 && size.height >= 1) {
        // 100 at the usual setting, 135 at the largest ordinary one, up to 310 for those who need it.
        const CGFloat percent = [UIFontMetrics.defaultMetrics scaledValueForValue:100 compatibleWithTraitCollection:self.traitCollection];
        zoom = app_zoom((uint32_t)lrint(percent), (float)MIN(size.width, size.height));
        size = CGSizeMake(size.width / zoom, size.height / zoom);
    }
    CGFloat scale = self.window.screen.scale * zoom;
    if (_suspended || !self.window || !validSurfaceGeometry(size, scale)) return;
    // Record reentrant geometry before the equality shortcut so A->B->A drops stale B.
    if (_inFlight || _flushingResize) {
        _pendingResize = YES;
        _pendingSize = size;
        _pendingScale = scale;
        _pendingZoom = zoom;
        return;
    }
    if (_handle && _renderer && CGSizeEqualToSize(_size, size) && _scale == scale) {
        _pendingResize = NO;
        return;
    }
    [self applyResize:size scale:scale zoom:zoom];
}

// after the finger lifts, the list keeps moving and slows down.
enum { SAMPLES = 8 };
static struct { double t, x, y; } samples[SAMPLES];
static unsigned sampleCount;
static void sample(UITouch *touch, UIView *view) {
    samples[sampleCount % SAMPLES].t = touch.timestamp;
    const CGPoint p = [touch locationInView:view];
    samples[sampleCount % SAMPLES].x = p.x;
    samples[sampleCount++ % SAMPLES].y = p.y;
}
/// Speed over the last 80 ms before `now`; 0 when the finger rested before lifting.
static CGPoint releaseVelocity(double now) {
    if (sampleCount < 2) return CGPointZero;
    unsigned last = sampleCount - 1, first = last;
    while (first > 0 && last - first < SAMPLES - 1 && now - samples[(first - 1) % SAMPLES].t <= 0.08) first--;
    double dt = samples[last % SAMPLES].t - samples[first % SAMPLES].t;
    if (dt < 0.004) return CGPointZero;
    return CGPointMake((samples[last % SAMPLES].x - samples[first % SAMPLES].x) / dt,
                       (samples[last % SAMPLES].y - samples[first % SAMPLES].y) / dt);
}
/// The app moves the way the finger went, so only the larger speed counts.
- (void)startFling:(CGPoint)v {
    _sideways = fabs(v.x) > fabs(v.y);
    const double velocity = _sideways ? v.x : v.y;
    _flingVelocity = fabs(velocity) < 50 ? 0 : MAX(-8000, MIN(8000, velocity));
    _flingRest = _flingTime = 0;
    if (_flingVelocity != 0 && !_suspended) _link.paused = NO;
}
- (void)flingAt:(double)time {
    if (_flingVelocity == 0) return;
    double dt = _flingTime > 0 ? MIN(100, MAX(0, (time - _flingTime) * 1000)) : 1000.0 / 60;
    _flingTime = time;
    double v = _flingVelocity;
    _flingRest += fling_step(&v, dt);
    _flingVelocity = v;
    int32_t whole = fixed(_flingRest);
    _flingRest -= whole / 16.0;
    // Bits 19-21: the momentum phase, as Android sends it.
    if (whole) [self send:Scroll mods:3u << 19 a:_sideways ? whole : 0 b:_sideways ? 0 : whole text:nil];
}

- (void)tick:(CADisplayLink *)link {
    if (_pendingResize) {
        [self flushPendingResize];
        return;
    }
    [self flingAt:link.targetTimestamp];
    [self send:_retry ? Resize : Tick mods:_retry && _finger ? ResizeKeepTouch : 0 a:fixed(_size.width) b:fixed(_size.height) text:nil];
}

- (NSRange)selection {
    NSString *current = _input.text ?: @"";
    UITextRange *r = _input.selectedTextRange;
    if (!r) return NSMakeRange(current.length, 0);
    NSInteger start = [_input offsetFromPosition:_input.beginningOfDocument toPosition:r.start];
    NSInteger len = [_input offsetFromPosition:r.start toPosition:r.end];
    if (start < 0) start = 0;
    if (len < 0) len = 0;
    NSUInteger uStart = MIN((NSUInteger)start, current.length);
    NSUInteger uLen = MIN((NSUInteger)len, current.length - uStart);
    return NSMakeRange(uStart, uLen);
}

// Mirrors Blood's focused field text and selection into the hidden UITextField.
- (void)mirror:(BOOL)edited {
    if (!_fieldText) return;
    BOOL switched = _mirrored != _field;
    if (!switched && _input.markedTextRange) return;
    NSString *current = _input.text ?: @"";
    NSRange at = _fieldSelection;
    if (edited && !switched) {
        // Keep UIKit's caret after an edit; if the app filtered the text, preserve distance from the end.
        at = [self selection];
        if (![current isEqualToString:_fieldText]) {
            NSUInteger tail = current.length >= NSMaxRange(at) ? current.length - NSMaxRange(at) : 0;
            at = NSMakeRange(_fieldText.length > tail ? _fieldText.length - tail : 0, 0);
        }
    }
    BOOL replaced = switched || ![current isEqualToString:_fieldText];
    if (replaced) _input.text = _fieldText;
    _mirrored = _field;
    NSUInteger n = _fieldText.length;
    NSUInteger start = MIN(at.location, n);
    NSUInteger end = MIN(NSMaxRange(at), n);
    NSRange clamped = NSMakeRange(start, end >= start ? end - start : 0);
    if (!replaced && NSEqualRanges(clamped, [self selection])) return;
    UITextPosition *a = [_input positionFromPosition:_input.beginningOfDocument offset:(NSInteger)clamped.location];
    UITextPosition *b = [_input positionFromPosition:_input.beginningOfDocument offset:(NSInteger)NSMaxRange(clamped)];
    if (a && b) _input.selectedTextRange = [_input textRangeFromPosition:a toPosition:b];
}

- (void)clearActiveTextInputResponder {
    BloodElement *prev = _inputElement;
    if (!prev) return;
    setTextInputResponder(prev, nil);
    _inputElement = nil;
}

// Connects the hidden UITextField solely to the currently focused, mirrored,
// enabled, editable text-field element so inactive fields never share it.
- (void)syncActiveTextInputResponder {
    BloodElement *target = nil;
    if (self.window && _wantsKeyboard && _input.isFirstResponder && _field && _mirrored == _field) {
        BloodElement *candidate = (BloodElement *)_elements[@(_field)];
        if (candidate && candidate.role == UI_A11Y_ROLE_TEXT_FIELD && !candidate.readOnly &&
            !(candidate.accessibilityTraits & UIAccessibilityTraitNotEnabled)) {
            target = candidate;
        }
    }
    BloodElement *prev = _inputElement;
    if (prev == target) return;
    if (prev) setTextInputResponder(prev, nil);
    if (target) setTextInputResponder(target, _input);
    _inputElement = target;
}

// Defers opening/closing the software keyboard while a touch is active so
// keyboardLayoutGuide resizes never cancel an in-flight button press or drag.
- (void)syncKeyboard:(BOOL)edited {
    if (_wantsKeyboard) {
        _mirroring = YES;
        if (_input.isFirstResponder) {
            [self mirror:edited];
        } else if (!_finger) {
            [self mirror:NO];
            if ([_input becomeFirstResponder]) [self mirror:NO];
        }
        _mirroring = NO;
    } else if (!_finger && (_input.isFirstResponder || _input.hasText || _mirrored)) {
        _mirroring = YES;
        if (_input.isFirstResponder) [_input resignFirstResponder];
        _input.text = @"";
        _mirrored = 0;
        _mirroring = NO;
    }
    [self syncActiveTextInputResponder];
}

- (BOOL)send:(uint32_t)kind mods:(uint32_t)mods a:(int32_t)a b:(int32_t)b text:(NSData *)text {
    return [self send:kind mods:mods a:a b:b text:text
                 atNs:(uint64_t)(CACurrentMediaTime() * 1e9)];
}

- (BOOL)send:(uint32_t)kind mods:(uint32_t)mods a:(int32_t)a b:(int32_t)b
        text:(NSData *)text atNs:(uint64_t)nowNs {
    if ((_suspended && !(kind == 265 && app_behind(a))) || !_renderer || !_handle || !NSThread.isMainThread) return NO;
    if (_inFlight) {
        if (kind == Resize) {
            _pendingResize = YES;
            _pendingSize = CGSizeMake((CGFloat)a / 16.0, (CGFloat)b / 16.0);
            _pendingScale = _scale;
            _pendingZoom = blood_zoom;
        }
        return NO;
    }
    uint64_t handle = _handle;
    NSNumber *key = @(handle);
    NSMapTable<NSNumber *, BloodSurface *> *active = activeSurfaces();
    if ([active objectForKey:key]) return NO;
    if (kind == Resize) _retry = NO;
    _inFlight = YES;
    [active setObject:self forKey:key];
    uint32_t requests = blood_ios_event(handle, kind, mods, a, b, nowNs,
                                        UIAccessibilityIsReduceMotionEnabled(),
                                        text.bytes, text.length);
    if ([active objectForKey:key] == self) [active removeObjectForKey:key];
    _inFlight = NO;
    if (blood_last_trap_code()) {
        NSLog(@"Blood frame failed: %s", blood_last_trap_msg());
        [self clearActiveTextInputResponder];
        _flingVelocity = 0;
        _pendingResize = NO;
        _retry = NO;
        _wantsFrame = NO;
        _link.paused = YES;
        return NO;
    }
    if (_suspended) return YES; // app events draw nothing; the next frame comes with the screen
    _wantsFrame = (requests & WantsFrame) != 0;
    [self updateLinkPaused];
    if (kind == Down && _finger) _controlDrag = (requests & Dragging) != 0;
    else if (!_finger) _controlDrag = NO;
    if (requests & Snapshot) {
        NSMutableData *data = [NSMutableData dataWithLength:8192];
        uint64_t n = blood_ios_snapshot(_handle, data.mutableBytes, data.length);
        if (n > data.length) {
            data.length = n;
            n = blood_ios_snapshot(_handle, data.mutableBytes, data.length);
        }
        NSError *error = nil;
        if (n && n <= data.length) data.length = n;
        if (!n || n > data.length || ![data writeToURL:_snapshotURL options:NSDataWritingAtomic error:&error])
            NSLog(@"Cannot save Blood snapshot: %@", error);
    }
    _editorBytes = requests >> 8;
    _wantsKeyboard = (requests & WantsKeyboard) != 0;
    [self syncKeyboard:kind == UI_EV_COMMIT || kind == UI_EV_PREEDIT];
    if (_pendingResize && !_suspended && !_flushingResize) {
        [self flushPendingResize];
    }
    return YES;
}

// app events wait here while the surface is suspended or not laid out yet.
- (void)postEvent:(int32_t)code data:(NSData *)data {
    if (!_posted) _posted = [NSMutableArray array];
    [_posted addObject:@[ @(code), data ?: NSData.data ]];
    [self flushPosted];
}
- (void)flushPosted {
    // Behind a locked screen the ones that must wait do not hold up the others.
    for (NSUInteger i = 0; i < _posted.count && !_inFlight;) {
        NSArray *next = _posted[i];
        if ([self send:265 mods:0 a:[next[0] intValue] b:0 text:next[1]]) [_posted removeObjectAtIndex:i];
        else if (_suspended) i++;
        else return;
    }
}

- (void)point:(uint32_t)kind at:(CGPoint)p {
    [self send:kind mods:0 a:fixed(p.x) b:fixed(p.y) text:nil];
}
- (void)hover:(UIHoverGestureRecognizer *)recognizer {
    if (!_finger) [self point:Move at:recognizer.state == UIGestureRecognizerStateEnded ? CGPointMake(-1, -1) : paged([recognizer locationInView:self])];
}
- (void)touchesBegan:(NSSet<UITouch *> *)touches withEvent:(UIEvent *)event {
    (void)event;
    UITouch *touch = touches.anyObject;
    if (!touch) return;
    CGPoint p = [touch locationInView:self];
    if (!isfinite(p.x) || !isfinite(p.y)) return;
    _finger = touch;
    _flingVelocity = 0; // the app knows that this touch only stops something
    [self letGo:0];
    app_past(_handle); // what coasting left over is not this finger's
    sampleCount = 0;
    sample(_finger, self);
    _origin = _previous = paged([_finger locationInView:self]);
    _dragging = _controlDrag = NO;
    [self point:Down at:_origin];
}
/// A finger that comes back takes up what the page was stretched by before the page scrolls again.
- (void)pull:(double *)dy {
    if (_pull == 0 || (_pull > 0) == (*dy > 0)) return;
    double back = fabs(*dy) < fabs(_pull) ? *dy : -_pull;
    *dy -= back;
    [self stretchBy:back];
}
/// The whole picture moves, so nothing is drawn anew for it.
- (void)stretchBy:(double)more {
    if (more == 0 || UIAccessibilityIsReduceMotionEnabled()) return;
    _pull += more;
    if (fabs(_pull) < 0.05) _pull = 0;
    self.transform = CGAffineTransformMakeTranslation(0, stretch(_pull * blood_zoom, self.bounds.size.height));
}
- (void)letGo:(NSTimeInterval)time {
    if (_pull == 0 && CGAffineTransformIsIdentity(self.transform)) return;
    _pull = 0;
    [UIView animateWithDuration:time delay:0 options:UIViewAnimationOptionAllowUserInteraction | UIViewAnimationOptionBeginFromCurrentState | UIViewAnimationOptionCurveEaseOut
        animations:^{ self.transform = CGAffineTransformIdentity; } completion:nil];
}
- (void)track:(UITouch *)touch {
    if (touch.timestamp > samples[(sampleCount - 1) % SAMPLES].t) sample(touch, self);
    CGPoint p = [touch locationInView:self];
    if (!isfinite(p.x) || !isfinite(p.y)) return;
    p.y += self.transform.ty; // this view itself moves when it is stretched
    p = paged(p);
    if (_controlDrag) {
        if (!CGPointEqualToPoint(p, _previous)) {
            _previous = p;
            [self point:Move at:p];
        }
        return;
    }
    if (!_dragging && hypot(p.x - _origin.x, p.y - _origin.y) > 7) {
        _dragging = YES;
        // The first report is the whole way so far: the app chooses the axis with it and moves nothing yet.
        [self point:UI_EV_BLUR at:_origin];
    }
    if (_dragging) {
        double dy = p.y - _previous.y;
        // EV_SCROLL uses content-motion sign (+b moves content down, matching AppKit scrollingDeltaY).
        [self pull:&dy];
        [self send:Scroll mods:0 a:fixed(p.x - _previous.x) b:fixed(dy) text:nil];
        [self stretchBy:app_past(_handle)];
        _previous = p;
    }
}
- (void)touchesMoved:(NSSet<UITouch *> *)touches withEvent:(UIEvent *)event {
    (void)event;
    if (_finger && [touches containsObject:_finger]) [self track:_finger];
}
- (void)touchesEnded:(NSSet<UITouch *> *)touches withEvent:(UIEvent *)event {
    (void)event;
    if (!_finger || ![touches containsObject:_finger]) return;
    UITouch *touch = _finger;
    [self track:touch];
    BOOL wasDragging = _dragging, pulled = _pull != 0;
    [self letGo:0.3];
    _finger = nil;
    _controlDrag = NO;
    _dragging = NO;
    if (!wasDragging) [self point:Up at:paged([touch locationInView:self])];
    else {
        [self syncKeyboard:NO];
        [self send:Scroll mods:DragEnded a:0 b:0 text:nil];
        if (!pulled) [self startFling:paged(releaseVelocity(touch.timestamp))];
    }
}
- (void)touchesCancelled:(NSSet<UITouch *> *)touches withEvent:(UIEvent *)event {
    (void)event;
    if (!_finger || (touches && ![touches containsObject:_finger])) return;
    _finger = nil;
    _controlDrag = NO;
    _dragging = NO;
    [self letGo:0.3];
    [self point:UI_EV_BLUR at:_origin];
}
- (BOOL)accessibilityScroll:(UIAccessibilityScrollDirection)direction {
    if (direction != UIAccessibilityScrollDirectionDown && direction != UIAccessibilityScrollDirectionUp) return NO;
    [self point:Move at:CGPointMake(_size.width / 2, _size.height / 2)];
    CGFloat delta = _size.height / 3 * (direction == UIAccessibilityScrollDirectionDown ? -1 : 1);
    [self send:Scroll mods:0 a:0 b:fixed(delta) text:nil];
    UIAccessibilityPostNotification(UIAccessibilityPageScrolledNotification, nil);
    return YES;
}
- (void)textFieldDidChangeSelection:(UITextField *)field {
    if (_mirroring || _inFlight || !_wantsKeyboard || _mirrored != _field || !_fieldText || field.markedTextRange) return;
    NSString *current = field.text ?: @"";
    if (![current isEqualToString:_fieldText]) return;
    NSRange r = [self selection];
    if (!NSEqualRanges(r, _fieldSelection)) {
        _fieldSelection = r;
        [self send:Select mods:0 a:(int32_t)r.location b:(int32_t)NSMaxRange(r) text:nil];
    }
}
- (void)edited:(NSNotification *)notification {
    (void)notification;
    if (_mirroring || !_wantsKeyboard) return;
    NSData *text = [(_input.text ?: @"") dataUsingEncoding:NSUTF8StringEncoding];
    [self send:_input.markedTextRange ? UI_EV_PREEDIT : UI_EV_COMMIT mods:0 a:(int32_t)[self selection].location b:(int32_t)NSMaxRange([self selection]) text:text]; // with the caret: drawing comes later
    [self textFieldDidChangeSelection:_input];
}
- (BOOL)textField:(UITextField *)field shouldChangeCharactersInRange:(NSRange)range replacementString:(NSString *)replacement {
    NSString *current = field.text ?: @"";
    if (NSMaxRange(range) > current.length) return NO;
    NSString *value = [current stringByReplacingCharactersInRange:range withString:replacement];
    NSUInteger oldBytes = [current lengthOfBytesUsingEncoding:NSUTF8StringEncoding];
    NSUInteger newBytes = [value lengthOfBytesUsingEncoding:NSUTF8StringEncoding];
    return (newBytes <= _editorBytes || newBytes < oldBytes) &&
           [value rangeOfCharacterFromSet:NSCharacterSet.newlineCharacterSet].location == NSNotFound;
}
- (BOOL)textFieldShouldReturn:(UITextField *)field {
    if (!field.markedTextRange) [self send:Key mods:0 a:UI_KEY_ENTER b:0 text:nil];
    return NO;
}
- (void)textFieldDidBeginEditing:(UITextField *)field {
    if (field == _input) [self syncActiveTextInputResponder];
}
- (void)textFieldDidEndEditing:(UITextField *)field {
    if (field == _input) [self clearActiveTextInputResponder];
}
- (void)pressesBegan:(NSSet<UIPress *> *)presses withEvent:(UIPressesEvent *)event {
    UIKey *key = presses.anyObject.key;
    if (key && (key.keyCode == UIKeyboardHIDUsageKeyboardEscape || key.keyCode == UIKeyboardHIDUsageKeyboardTab ||
                key.keyCode == UIKeyboardHIDUsageKeyboardReturnOrEnter)) {
        int code = key.keyCode == UIKeyboardHIDUsageKeyboardEscape ? UI_KEY_ESCAPE :
            key.keyCode == UIKeyboardHIDUsageKeyboardTab ? UI_KEY_TAB : UI_KEY_ENTER;
        [self send:Key mods:key.modifierFlags & UIKeyModifierShift ? 2 : 0 a:code b:0 text:nil];
    } else [super pressesBegan:presses withEvent:event];
}
@end

@implementation BloodViewController {
    NSURL *_url;
    BloodSurface *_surface;
}

- (void)setHidesHome:(BOOL)hides {
    if (_hidesHome == hides) return;
    _hidesHome = hides;
    [self setNeedsUpdateOfHomeIndicatorAutoHidden];
}
- (BOOL)prefersHomeIndicatorAutoHidden { return _hidesHome; }

- (void)postEvent:(int32_t)code data:(NSData *)data {
    [self loadViewIfNeeded];
    [_surface postEvent:code data:data];
}
- (void)startFling:(double)velocity { [_surface startFling:CGPointMake(0, velocity)]; }
- (instancetype)initWithSnapshotURL:(NSURL *)url {
    if ((self = [super initWithNibName:nil bundle:nil])) _url = url;
    return self;
}
- (void)viewDidLoad {
    [super viewDidLoad];
    BloodSurface *surface = [[BloodSurface alloc] initWithFrame:CGRectZero];
    surface.snapshotURL = _url;
    _surface = surface;
    surface.translatesAutoresizingMaskIntoConstraints = NO;
    [self.view addSubview:surface];
    UILayoutGuide *safe = self.view.safeAreaLayoutGuide;
    self.view.keyboardLayoutGuide.usesBottomSafeArea = NO; // the lists run on under the home line
    [NSLayoutConstraint activateConstraints:@[
        [surface.topAnchor constraintEqualToAnchor:self.view.topAnchor], // pictures run on under the clock
        [surface.leadingAnchor constraintEqualToAnchor:safe.leadingAnchor],
        [surface.trailingAnchor constraintEqualToAnchor:safe.trailingAnchor],
        [surface.bottomAnchor constraintEqualToAnchor:self.view.keyboardLayoutGuide.topAnchor]
    ]];
}
- (void)viewSafeAreaInsetsDidChange { [super viewSafeAreaInsetsDidChange]; if (self.edgesChanged) self.edgesChanged(); }
@end
