#import "Own.h"
#import "Stage.h"
#include <Libmpv/mpv/client.h>
#include <Network/Network.h>
#include <stdatomic.h>
#include "address.h"
#include "shell.h"
#include "tries.h"

static const CFTimeInterval OPEN_LIMIT = 20, SLOW_LIMIT = 60, STALL = 1.0;
/// What Blood calls the reasons.
static NSString *const WHY[] = { [TRIES_UNAVAILABLE] = @"unavailable", [TRIES_NO_NETWORK] = @"no_network", [TRIES_REFUSED] = @"refused", [TRIES_TOO_MANY] = @"refused", [TRIES_NOT_FOUND] = @"not_found", [TRIES_UNSUPPORTED] = @"unsupported" };

static void note(NSString *line);

@implementation VideoLayer
// MoltenVK shrinks the drawable to 1x1 to finish a presentation early, which flickers and may stay (mpv pull request 13651).
// While the phone turns it also puts back the size it read a moment ago: the view alone knows the size.
- (void)setDrawableSize:(CGSize)s {
    if (self.fit.width > 1 && !CGSizeEqualToSize(s, self.fit)) return;
    if (s.width > 1 && s.height > 1) [super setDrawableSize:s];
}
/// True: the size is another one.
- (BOOL)take:(CGSize)points scale:(CGFloat)k {
    self.contentsScale = k;
    const CGSize now = CGSizeMake(points.width * k, points.height * k);
    if (CGSizeEqualToSize(now, self.drawableSize)) return NO;
    self.fit = now;
    self.drawableSize = now;
    return YES;
}
@end

/// What mpv last said about the open stream. Written on the mpv queue, read on the main thread.
typedef struct {
    _Atomic uint32_t load;     // the load these belong to
    _Atomic uint32_t shown;    // how often pictures (re)started: after opening and after each jump
    _Atomic bool sound;        // it has no picture, as with a radio station
    _Atomic double time, length;
    _Atomic bool waiting, paused;
    _Atomic double ahead;      // seconds of the film that are here and not yet played
    _Atomic int64_t speed;     // bytes a second that come in
} Said;

@interface Own : NSObject <NSURLSessionDataDelegate>
@end

@implementation Own {
    VideoView *_view;
    void (^_post)(uint32_t, NSData *);
    // mpv may make its caller wait, so the main thread never calls it: everything goes through this queue.
    dispatch_queue_t _queue;
    mpv_handle *_mpv;          // one for the life of the app; used on _queue only
    uint32_t _loaded;          // the load that mpv holds; _queue only
    BOOL _dark;                // the app is behind: no picture is drawn; _queue only
    BOOL _tall;                // _queue only, like the next four
    int _nudge;
    int64_t _shapeW, _shapeH;
    CGSize _wide;              // what the layer measures, in pixels
    uint32_t _settling;
    int _size, _httpCode;      // _queue only
    char *_agent;              // mpv's own name; _queue only
    Said _said;
    // Main thread:
    uint32_t _turn;            // Blood's number of the stream
    uint32_t _load;            // counts loads: a new try is a new one
    NSString *_url;
    NSDictionary<NSString *, NSString *> *_says; // what its server wants to be told: never noted
    BOOL _live, _open, _seen, _resting, _chosen, _wantPause;
    BOOL _behind;              // the app left the screen and plays on
    BOOL _closing;             // the next one may be waiting for it
    /// The question for the status is a connection too: nothing opens before it is gone.
    NSURLSessionTask *_asking;
    NSMutableArray<void (^)(void)> *_afterAsking;
    struct tries _tries;       // the rule is in tries.c; this file only carries it out
    nw_path_monitor_t _net;
    BOOL _offline;
    double _keep, _lastTime;
    CFTimeInterval _began, _moved, _told, _heard, _made, _here;
    NSString *_phase, *_why;
    NSArray *_audio, *_subs;
    NSTimer *_timer;
}

static void woken(void *me) {
    Own *p = (__bridge Own *)me;
    dispatch_async(p->_queue, ^{ [p drain]; });
}

static void note(NSString *line) { app_note((const uint8_t *)line.UTF8String, strlen(line.UTF8String)); }

- (instancetype)initUnder:(AppView *)under post:(void (^)(uint32_t, NSData *))post {
    if (!(self = [super init])) return nil;
    _post = [post copy];
    _phase = @"idle"; _audio = _subs = @[]; _size = 1;
    _view = stage_view(under);
    _queue = dispatch_queue_create("own.mpv", dispatch_queue_attr_make_with_qos_class(DISPATCH_QUEUE_SERIAL, QOS_CLASS_USER_INITIATED, 0));
    __weak Own *me = self;
    _view.resized = ^{
        Own *p = me;
        if (!p) return;
        BOOL tall = p->_view.bounds.size.height > p->_view.bounds.size.width;
        CGSize wide = p->_view.metal.drawableSize;
        dispatch_async(p->_queue, ^{
            p->_tall = tall;
            p->_wide = wide;
            // Nothing can draw the last picture of an ended film again, and it would lie askew.
            if (!p->_loaded) dispatch_async(dispatch_get_main_queue(), ^{ [p->_view show:NO]; });
            [p resize];
        });
    };
    _tall = _view.bounds.size.height > _view.bounds.size.width;
    _wide = _view.metal.drawableSize;
    int64_t layer = (int64_t)(__bridge void *)_view.metal;
    dispatch_async(_queue, ^{ [self start:layer]; });
    _made = CACurrentMediaTime();
    _net = nw_path_monitor_create();
    nw_path_monitor_set_queue(_net, dispatch_get_main_queue());
    nw_path_monitor_set_update_handler(_net, ^(nw_path_t path) { Own *p = me; if (p) p->_offline = nw_path_get_status(path) == nw_path_status_unsatisfied; });
    nw_path_monitor_start(_net);
    stage_watch(^(void (^done)(void)) { [me leftThen:done]; }, ^{ [me back]; }, ^{ [me pause]; });
    return self;
}

#pragma mark On the mpv queue

- (void)start:(int64_t)layer {
    _mpv = mpv_create();
    if (!_mpv) { note(@"OWN mpv missing"); return; }
    mpv_set_option(_mpv, "wid", MPV_FORMAT_INT64, &layer);
    static const char *const options[][2] = {
        { "config", "no" }, { "terminal", "no" }, { "idle", "yes" }, { "osd-level", "0" },
        { "input-default-bindings", "no" }, { "input-vo-keyboard", "no" }, { "load-scripts", "no" },
        { "vo", "gpu-next" }, { "gpu-api", "vulkan" }, { "gpu-context", "moltenvk" }, { "hwdec", "videotoolbox" },
        { "target-colorspace-hint", "no" }, { "alang", "tur,tr" }, { "sid", "no" }, { "sub-font", "Helvetica Neue" },
        { "sub-use-margins", "no" }, { "sub-scale-with-window", "no" },
        { "cache-pause-initial", "no" }, { "network-timeout", "20" },
        { "demuxer-max-bytes", "64MiB" }, { "demuxer-max-back-bytes", "16MiB" },
    };
    for (size_t i = 0; i < sizeof options / sizeof *options; i++) mpv_set_option_string(_mpv, options[i][0], options[i][1]);
    int e = mpv_initialize(_mpv);
    if (e < 0) note([NSString stringWithFormat:@"OWN mpv start=%s", mpv_error_string(e)]);
    mpv_request_log_messages(_mpv, "warn"); // read for the HTTP status only: they may hold addresses
    mpv_observe_property(_mpv, 0, "time-pos", MPV_FORMAT_DOUBLE);
    mpv_observe_property(_mpv, 0, "duration", MPV_FORMAT_DOUBLE);
    mpv_observe_property(_mpv, 0, "pause", MPV_FORMAT_FLAG);
    mpv_observe_property(_mpv, 0, "paused-for-cache", MPV_FORMAT_FLAG);
    mpv_observe_property(_mpv, 0, "track-list", MPV_FORMAT_NODE);
    mpv_observe_property(_mpv, 0, "demuxer-cache-duration", MPV_FORMAT_DOUBLE);
    mpv_observe_property(_mpv, 0, "cache-speed", MPV_FORMAT_INT64);
    mpv_set_wakeup_callback(_mpv, woken, (__bridge void *)self);
    _agent = mpv_get_property_string(_mpv, "user-agent");
    [self resize];
}

- (void)resize {
    // The picture is small on an upright phone.
    double scale = (_tall ? 1.7 : 1.1) * (_size == 0 ? 0.75 : _size == 2 ? 1.35 : 1);
    mpv_set_property(_mpv, "sub-scale", MPV_FORMAT_DOUBLE, &scale);
    if (!_loaded) return;
    [self nudge];
    [self settle:20];
}

/// mpv reads the size of the layer only when the picture's own shape changes, and nothing else makes it
/// look again without a gap. So the shape is changed by a few pixels at most, each time to another one of four:
/// between only two, a second change that comes before mpv drew would take back the first.
- (void)nudge {
    if (_nudge == 0 && (mpv_get_property(_mpv, "video-params/dw", MPV_FORMAT_INT64, &_shapeW) < 0 || mpv_get_property(_mpv, "video-params/dh", MPV_FORMAT_INT64, &_shapeH) < 0)) return;
    _nudge = (_nudge + 1) % 4;
    mpv_set_property_string(_mpv, "video-aspect-override", _nudge ? [NSString stringWithFormat:@"%lld:%lld", _shapeW + _nudge, _shapeH].UTF8String : "no");
    int paused = 0;
    mpv_get_property(_mpv, "pause", MPV_FORMAT_FLAG, &paused);
    if (paused) mpv_command(_mpv, (const char *[]){ "seek", "0", "relative+exact", NULL }); // draws the picture again
}

/// Looks until mpv draws for the size the layer has now: it may have read it while the phone was still turning.
- (void)settle:(int)left {
    const uint32_t turn = ++_settling, load = _loaded;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 150 * NSEC_PER_MSEC), _queue, ^{
        if (turn != self->_settling || !load || load != self->_loaded || self->_dark) return;
        int64_t w = 0, h = 0;
        mpv_get_property(self->_mpv, "osd-dimensions/w", MPV_FORMAT_INT64, &w);
        mpv_get_property(self->_mpv, "osd-dimensions/h", MPV_FORMAT_INT64, &h);
        if (fabs(w - self->_wide.width) <= 1 && fabs(h - self->_wide.height) <= 1) return;
        note([NSString stringWithFormat:@"OWN size %lldx%lld wanted %.0fx%.0f left=%d", w, h, self->_wide.width, self->_wide.height, left]);
        if (left == 0) return;
        [self nudge];
        [self settle:left - 1];
    });
}

/// Ends the stream and returns when mpv has let go of it, and so of the connection.
- (void)unload {
    _loaded = 0;
    note([NSString stringWithFormat:@"OWN stop at=%.3f", [NSDate date].timeIntervalSince1970]);
    double t = CACurrentMediaTime();
    mpv_command(_mpv, (const char *[]){ "stop", NULL });
    // "idle-active" says yes at once. The end of the file is told after the connection was closed.
    while (CACurrentMediaTime() - t < 10) {
        mpv_event_id e = mpv_wait_event(_mpv, 0.05)->event_id;
        if (e == MPV_EVENT_END_FILE || e == MPV_EVENT_IDLE) break;
    }
    if (CACurrentMediaTime() - t > 1) note([NSString stringWithFormat:@"OWN slow stop ms=%.0f", (CACurrentMediaTime() - t) * 1000]);
    [self drain]; // what the old stream still had to say
    note([NSString stringWithFormat:@"OWN free at=%.3f", [NSDate date].timeIntervalSince1970]);
}

/// What the next stream's server wants to be told. Said anew for every stream, so that nothing of the last one goes along.
- (void)tell:(NSDictionary<NSString *, NSString *> *)says {
    mpv_node all[ADDRESS_MOST]; int n = 0; // as a list and not as a text, in which a comma would part it
    // Referer is among them: mpv's own "referrer" cannot be taken back, it would go out empty from then on.
    for (NSString *name in says) {
        if ([name isEqual:@"User-Agent"] || n == ADDRESS_MOST) continue;
        all[n++] = (mpv_node){ .format = MPV_FORMAT_STRING, .u.string = (char *)[NSString stringWithFormat:@"%@: %@", name, says[name]].UTF8String };
    }
    mpv_node fields = { .format = MPV_FORMAT_NODE_ARRAY, .u.list = &(mpv_node_list){ .num = n, .values = all } };
    if (mpv_set_property(_mpv, "http-header-fields", MPV_FORMAT_NODE, &fields) < 0) note(@"OWN headers not taken");
    mpv_set_property_string(_mpv, "user-agent", says[@"User-Agent"].UTF8String ?: _agent ?: "");
}

- (void)load:(const char *)url telling:(NSDictionary *)says from:(double)from as:(uint32_t)load quiet:(BOOL)quiet {
    _httpCode = 0;
    _said.shown = 0; _said.sound = false; _said.time = -1; _said.length = 0; _said.waiting = false; _said.paused = false; _said.ahead = 0; _said.speed = 0;
    _said.load = load;
    int off = 0, mute = quiet;
    mpv_set_property(_mpv, "pause", MPV_FORMAT_FLAG, &off);
    mpv_set_property(_mpv, "mute", MPV_FORMAT_FLAG, &mute);
    mpv_set_property_string(_mpv, "vid", _dark ? "no" : "auto");
    mpv_set_property_string(_mpv, "sid", "no");
    mpv_set_property_string(_mpv, "aid", "auto");
    mpv_set_property_string(_mpv, "video-aspect-override", "no"); _nudge = 0;
    mpv_set_property_string(_mpv, "start", from > 0 ? [NSString stringWithFormat:@"%.3f", from].UTF8String : "none");
    [self tell:says];
    _loaded = load;
    int e = mpv_command(_mpv, (const char *[]){ "loadfile", url, "replace", NULL });
    if (e < 0) [self ended:YES load:load code:0];
}

- (void)drain {
    for (;;) {
        mpv_event *e = mpv_wait_event(_mpv, 0);
        if (e->event_id == MPV_EVENT_NONE) return;
        uint32_t load = _loaded;
        if (!load) continue;
        switch (e->event_id) {
            case MPV_EVENT_PLAYBACK_RESTART: {
                int out = 0;
                bool unseen = false; // it has a picture, and nobody looks
                mpv_get_property(_mpv, "vo-configured", MPV_FORMAT_FLAG, &out);
                if (!out) { // a radio station never has a picture
                    int64_t v = 0, a = 0;
                    const bool sound = mpv_get_property(_mpv, "current-tracks/video/id", MPV_FORMAT_INT64, &v) < 0 && mpv_get_property(_mpv, "current-tracks/audio/id", MPV_FORMAT_INT64, &a) >= 0;
                    const bool pictured = sound && [self pictured];
                    if (pictured && !_dark) { [self blind:load]; break; } // mpv would play its sound to a black screen
                    unseen = pictured;
                    _said.sound = sound && !pictured;
                }
                if (out || unseen || _said.sound) _said.shown++;
                break;
            }
            case MPV_EVENT_END_FILE: {
                mpv_event_end_file *end = e->data;
                _loaded = 0; // closed already: there is no second end to wait for
                if (end->reason == MPV_END_FILE_REASON_EOF) [self ended:NO load:load code:0];
                if (end->reason == MPV_END_FILE_REASON_ERROR) [self ended:YES load:load code:_httpCode];
                break;
            }
            case MPV_EVENT_LOG_MESSAGE: {
                const char *at = strstr(((mpv_event_log_message *)e->data)->text, "HTTP error ");
                if (at) _httpCode = atoi(at + 11);
                break;
            }
            case MPV_EVENT_PROPERTY_CHANGE: [self property:e->data load:load]; break;
            default: break;
        }
    }
}

/// Whether the stream has a picture, one that mpv may be unable to decode. The cover of a song is none.
- (BOOL)pictured {
    int64_t n = 0;
    mpv_get_property(_mpv, "track-list/count", MPV_FORMAT_INT64, &n);
    for (int64_t i = 0; i < n; i++) {
        char *type = mpv_get_property_string(_mpv, [NSString stringWithFormat:@"track-list/%lld/type", i].UTF8String);
        int cover = 0;
        mpv_get_property(_mpv, [NSString stringWithFormat:@"track-list/%lld/albumart", i].UTF8String, MPV_FORMAT_FLAG, &cover);
        const BOOL video = type && !strcmp(type, "video") && !cover;
        mpv_free(type);
        if (video) return YES;
    }
    return NO;
}

- (void)blind:(uint32_t)load {
    dispatch_async(dispatch_get_main_queue(), ^{ if (load == self->_load && self->_open && !self->_resting) [self broke:TRIES_UNSUPPORTED]; });
}

- (void)property:(mpv_event_property *)p load:(uint32_t)load {
    if (!strcmp(p->name, "track-list") && p->format == MPV_FORMAT_NODE) { [self tracks:p->data load:load]; return; }
    if (p->format == MPV_FORMAT_DOUBLE) {
        double v = *(double *)p->data;
        if (!strcmp(p->name, "time-pos")) _said.time = v; else if (!strcmp(p->name, "duration")) _said.length = v; else _said.ahead = v;
    } else if (p->format == MPV_FORMAT_INT64) {
        _said.speed = *(int64_t *)p->data;
    } else if (p->format == MPV_FORMAT_FLAG) {
        bool v = *(int *)p->data;
        if (!strcmp(p->name, "pause")) _said.paused = v; else _said.waiting = v;
    }
}

static const mpv_node *entry(const mpv_node *map, const char *key) {
    if (map->format != MPV_FORMAT_NODE_MAP) return NULL;
    for (int i = 0; i < map->u.list->num; i++) if (!strcmp(map->u.list->keys[i], key)) return &map->u.list->values[i];
    return NULL;
}
static NSString *text(const mpv_node *map, const char *key) {
    const mpv_node *n = entry(map, key);
    NSString *s = n && n->format == MPV_FORMAT_STRING ? @(n->u.string) : nil;
    return [[s componentsSeparatedByCharactersInSet:NSCharacterSet.controlCharacterSet] componentsJoinedByString:@" "] ?: @"";
}

- (void)tracks:(const mpv_node *)list load:(uint32_t)load {
    if (list->format != MPV_FORMAT_NODE_ARRAY) return;
    NSMutableArray *audio = [NSMutableArray array], *subs = [NSMutableArray array];
    BOOL chosen = NO;
    for (int i = 0; i < list->u.list->num; i++) {
        const mpv_node *t = &list->u.list->values[i], *id = entry(t, "id"), *on = entry(t, "selected");
        NSString *type = text(t, "type");
        if (!id) continue;
        BOOL sound = [type isEqual:@"audio"];
        if (!sound && ![type isEqual:@"sub"]) continue;
        BOOL now = on && on->u.flag;
        if (sound) chosen |= now;
        [sound ? audio : subs addObject:@{ @"id": @(id->u.int64), @"lang": text(t, "lang"), @"name": text(t, "title"), @"on": @(now) }];
    }
    // mpv lists the tracks before it picks one.
    if (audio.count && !chosen && !_said.shown) return;
    dispatch_async(dispatch_get_main_queue(), ^{ if (load == self->_load && self->_open) [self found:audio subs:subs]; });
}

- (void)ended:(BOOL)broken load:(uint32_t)load code:(int)code {
    dispatch_async(dispatch_get_main_queue(), ^{
        if (load != self->_load || !self->_open || self->_resting) return;
        double time = self->_said.time, length = self->_said.length;
        note([NSString stringWithFormat:@"OWN end broken=%d at=%.0f of=%.0f code=%d", broken, time, length, code]);
        // A lost connection looks like the end of the file; a live stream has no end at all.
        if (!broken && self->_seen && !self->_live && length > 0 && time > length - 15) {
            self->_keep = 0; self->_resting = YES; // from the start, if it is played again
            [self unloadThen:nil];
            [self say:@"ended"];
            return;
        }
        if (code) [self broke:tries_status(code)];
        else if (self->_seen) [self broke:TRIES_UNAVAILABLE];
        else [self ask];
    });
}

#pragma mark Tracks

static BOOL turkish(NSDictionary *t) {
    NSString *lang = [t[@"lang"] lowercaseString], *name = [t[@"name"] lowercaseString];
    return [lang isEqual:@"tr"] || [lang isEqual:@"tur"] || [lang hasPrefix:@"tr-"] || [lang hasPrefix:@"tr_"]
        || [name containsString:@"türk"] || [name containsString:@"turk"];
}

- (void)found:(NSArray *)audio subs:(NSArray *)subs {
    _audio = audio; _subs = subs;
    if (!_chosen) {
        _chosen = YES;
        NSDictionary *on = nil, *first = nil;
        for (NSDictionary *t in audio) { if ([t[@"on"] boolValue]) on = t; if (!first && turkish(t)) first = t; }
        if (first && on && !turkish(on)) { [self set:"aid" to:[first[@"id"] stringValue]]; on = first; }
        // Turkish sound needs no subtitles; without it they are on when there are Turkish ones.
        if (!on || !turkish(on)) for (NSDictionary *t in subs) if (turkish(t)) { [self set:"sid" to:[t[@"id"] stringValue]]; break; }
    }
    [self say:_phase];
}

#pragma mark Opening and closing

- (void)unloadThen:(void (^)(void))next {
    _load++;
    [_timer invalidate]; _timer = nil;
    dispatch_async(_queue, ^{
        if (self->_loaded) [self unload];
        dispatch_async(dispatch_get_main_queue(), ^{
            if (!self->_asking) { if (next) next(); return; }
            if (!self->_afterAsking) self->_afterAsking = [NSMutableArray new];
            if (next) [self->_afterAsking addObject:next];
            [self->_asking cancel];
        });
    });
}

- (void)begin {
    NSURL *url = [NSURL URLWithString:_url];
    if (!url) { [self say:@"failed" why:@"not_found"]; return; }
    _load++;
    _resting = NO; _lastTime = -1;
    _began = _moved = CACurrentMediaTime(); _here = 0;
    uint32_t load = _load;
    double from = _live ? 0 : _keep;
    NSDictionary *says = _says;
    // Only for measuring, and only for ten minutes: the app may stay open long after, in somebody's hand.
    BOOL quiet = [NSProcessInfo.processInfo.arguments containsObject:@"quiet"] && CACurrentMediaTime() - _made < 600;
    stage_sound(YES);
    dispatch_async(_queue, ^{ if (self->_mpv) [self load:url.absoluteString.UTF8String telling:says from:from as:load quiet:quiet]; });
    if (_wantPause) [self set:"pause" to:@"yes"];
    [_timer invalidate];
    __weak Own *me = self;
    _timer = [NSTimer timerWithTimeInterval:0.1 repeats:YES block:^(NSTimer *t) { (void)t; [me look]; }];
    [NSRunLoop.mainRunLoop addTimer:_timer forMode:NSRunLoopCommonModes];
}

/// The address, and what stands behind it for its server.
- (void)take:(NSString *)text {
    struct address *a = address_of(text.UTF8String ?: "");
    NSMutableDictionary *says = [NSMutableDictionary dictionary];
    for (int i = 0; a && i < a->n; i++) says[@(a->said[i].name)] = @(a->said[i].value);
    _url = a ? @(a->url) : text; _says = says;
    free(a);
}

- (void)count {
    dispatch_async(_queue, ^{
        if (!self->_mpv) return;
        NSMutableString *line = [NSMutableString stringWithString:@"OWN count"];
        for (NSString *k in @[ @"video-params/w", @"hwdec-current", @"time-pos", @"frame-drop-count", @"decoder-frame-drop-count", @"vo-delayed-frame-count", @"estimated-vf-fps" ]) {
            char *v = mpv_get_property_string(self->_mpv, k.UTF8String);
            [line appendFormat:@" %@=%s", k, v ?: "-"];
            mpv_free(v);
        }
        note(line);
    });
}

- (void)order:(NSDictionary *)o turn:(uint32_t)turn {
    NSString *t = o[@"t"];
    if ([t isEqual:@"frame"]) {
        const BOOL full = [o[@"full"] boolValue];
        const CGRect to = stage_place(_view, full, CGRectMake([o[@"x"] doubleValue], [o[@"y"] doubleValue], [o[@"w"] doubleValue], [o[@"h"] doubleValue]));
        note([NSString stringWithFormat:@"OWN frame full=%d w=%.0f at=%.2f", full, to.size.width, CACurrentMediaTime()]);
        return;
    }
    if ([t isEqual:@"open"]) {
        _turn = turn; [self take:o[@"url"]]; _live = [o[@"live"] boolValue]; _keep = [o[@"from"] doubleValue] / 1000;
        [_view show:NO]; // the last picture of another film would stay behind this one until it opens
        _open = YES; _seen = _chosen = _wantPause = NO; _tries = (struct tries){ 0 }; _why = nil; _phase = @"opening"; _audio = _subs = @[];
        [self hold];
        int size = [o[@"size"] intValue];
        NSString *level = [o[@"level"] stringValue] ?: @"100"; // the Mac's keys change it; a phone has its own buttons
        dispatch_async(_queue, ^{
            self->_size = size;
            if (self->_mpv) mpv_set_property_string(self->_mpv, "volume", level.UTF8String);
        });
        [self unloadThen:^{ if (turn == self->_turn && self->_open) [self begin]; }];
        return;
    }
    if (turn != _turn || !_open) return;
    if ([t isEqual:@"close"]) {
        _open = NO; _phase = @"idle";
        stage_alone(_view, NO);
        stage_awake(NO);
        [self hold];
        _closing = YES;
        [self unloadThen:^{
            self->_closing = NO;
            if (!self->_open && !self->_behind) stage_sound(NO); // behind a locked screen `hold` ends it: the next one may follow
            self->_post(turn, [@"{\"t\":\"closed\"}" dataUsingEncoding:NSUTF8StringEncoding]);
        }];
    } else if ([t isEqual:@"pause"]) [self pause];
    else if ([t isEqual:@"park"]) [self rest];
    else if ([t isEqual:@"resume"]) {
        _wantPause = NO;
        if (_resting) { _tries = (struct tries){ 0 }; [self say:@"opening"]; [self begin]; return; }
        stage_sound(YES);
        [self set:"pause" to:@"no"];
    } else if ([t isEqual:@"seek"]) {
        double to = [o[@"pos"] doubleValue] / 1000;
        _keep = to;
        // An exact jump decodes from the last whole picture on; far away nobody notices the difference.
        BOOL far = fabs(to - _said.time) > 60;
        NSString *at = [NSString stringWithFormat:@"%.3f", to];
        dispatch_async(_queue, ^{
            if (self->_loaded) mpv_command(self->_mpv, (const char *[]){ "seek", at.UTF8String, far ? "absolute+keyframes" : "absolute+exact", NULL });
        });
    } else if ([t isEqual:@"volume"]) { [self set:"volume" to:[o[@"level"] stringValue]];
    } else if ([t isEqual:@"audio"]) [self set:"aid" to:[o[@"id"] stringValue]];
    else if ([t isEqual:@"subtitle"]) [self set:"sid" to:[o[@"id"] intValue] < 0 ? @"no" : [o[@"id"] stringValue]];
    else if ([t isEqual:@"subsize"]) {
        int size = [o[@"size"] intValue];
        dispatch_async(_queue, ^{ self->_size = size; if (self->_mpv) [self resize]; });
    }
}

- (void)pause {
    if (!_open) return;
    _wantPause = YES;
    // A channel goes on with what is on air then, so the connection is of no use. And an app that sleeps could not let go of it later.
    if (((_live && _seen) || _behind) && !_resting) { [self rest]; return; }
    [self set:"pause" to:@"yes"];
    [self hold];
}

/// Paused without a connection.
- (void)rest {
    if (_resting) return;
    _resting = YES;
    [self unloadThen:nil];
    [self say:@"paused"];
}

- (void)set:(const char *)name to:(NSString *)value {
    dispatch_async(_queue, ^{ if (self->_loaded) mpv_set_property_string(self->_mpv, name, value.UTF8String); });
}

#pragma mark Watching

- (void)look {
    if (!_open || _resting || _said.load != _load) return;
    CFTimeInterval now = CACurrentMediaTime();
    double time = _said.time;
    if (time != _lastTime) { _lastTime = time; _moved = now; }
    if (_said.shown && time >= 0) {
        if (!_seen) {
            _seen = YES;
            [_view show:!_said.sound];
            // The phone may have been turned since the last film: mpv keeps the old size for a film of the same shape.
            dispatch_async(_queue, ^{ [self settle:20]; });
            note([NSString stringWithFormat:@"OWN play first_ms=%.0f", (now - _began) * 1000]); }
        if (!_live) _keep = time;
    } else if (now - _began > OPEN_LIMIT) {
        // A film that is here and shows nothing cannot be decoded. One that still comes in is only slow.
        if (_said.ahead <= 2) _here = 0; else if (!_here) _here = now;
        const BOOL here = _here && now - _here > 3;
        if (here || (!_here && (_said.speed <= 0 || now - _began > SLOW_LIMIT))) { [self broke:here ? TRIES_UNSUPPORTED : TRIES_UNAVAILABLE]; return; }
    }
    BOOL still = _said.waiting || now - _moved > STALL;
    NSString *phase = !_seen ? @"opening" : _said.paused ? @"paused" : !_said.shown || still ? @"waiting" : @"playing";
    if (_said.speed > 0) _heard = now;
    tries_plays(&_tries, now, [phase isEqual:@"playing"], _heard);
    if (![phase isEqual:_phase] || now - _told > 1) [self say:phase];
}

/// Lets go of the stream and takes it up again where that may help.
- (void)broke:(enum tries_why)why {
    if (why == TRIES_UNAVAILABLE && _offline) why = TRIES_NO_NETWORK;
    const double wait = tries_next(&_tries, CACurrentMediaTime(), _seen, &why);
    note([NSString stringWithFormat:@"OWN broke why=%@ try=%d calls=%d wait=%.0f", WHY[why], _tries.n, _tries.made, wait]);
    if (wait < 0) {
        [self unloadThen:^{}];
        _resting = YES;
        [self say:@"failed" why:WHY[why]];
        return;
    }
    _resting = YES;
    uint32_t turn = _turn;
    [self unloadThen:^{
        uint32_t load = self->_load;
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(wait * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{
            if (self->_open && turn == self->_turn && load == self->_load && self->_resting && !self->_wantPause) [self begin];
        });
    }];
    [self say:_seen ? @"waiting" : @"opening" why:WHY[why]];
}

- (void)say:(NSString *)phase { [self say:phase why:nil]; }
- (void)say:(NSString *)phase why:(NSString *)why {
    if (!_open) return;
    _phase = phase; _told = CACurrentMediaTime();
    [self hold];
    if (why || [phase isEqual:@"playing"]) _why = why;
    stage_awake(!([phase isEqual:@"paused"] || [phase isEqual:@"ended"] || [phase isEqual:@"failed"]));
    NSDictionary *o = @{ @"t": @"state", @"phase": phase, @"sound": @((BOOL)_said.sound), @"why": _why ?: @"", @"pos": @((uint64_t)(_live ? 0 : MAX(_keep, 0) * 1000)),
        @"dur": @((uint64_t)(_live ? 0 : MAX(_said.length, 0) * 1000)), @"audio": _audio, @"subs": _subs };
    _post(_turn, [NSJSONSerialization dataWithJSONObject:o options:0 error:nil]);
}

/// mpv gave no HTTP status, so the server is asked once more for the first byte, after the stream is closed.
- (void)ask {
    _resting = YES;
    [self unloadThen:^{
        uint32_t load = self->_load;
        NSURL *url = [NSURL URLWithString:self->_url];
        if (!url || !self->_open) return;
        NSMutableURLRequest *ask = [NSMutableURLRequest requestWithURL:url cachePolicy:NSURLRequestReloadIgnoringLocalCacheData timeoutInterval:8];
        for (NSString *name in self->_says) [ask setValue:self->_says[name] forHTTPHeaderField:name];
        if (self->_says[@"Cookie"]) ask.HTTPShouldHandleCookies = NO; // else the system puts its own in that place
        [ask setValue:@"bytes=0-0" forHTTPHeaderField:@"Range"];
        NSURLSession *session = [NSURLSession sessionWithConfiguration:NSURLSessionConfiguration.ephemeralSessionConfiguration delegate:self delegateQueue:NSOperationQueue.mainQueue];
        NSURLSessionDataTask *task = [session dataTaskWithRequest:ask];
        task.taskDescription = @(load).stringValue;
        self->_asking = task;
        [task resume];
        [session finishTasksAndInvalidate];
    }];
}

- (void)URLSession:(NSURLSession *)s dataTask:(NSURLSessionDataTask *)task didReceiveResponse:(NSURLResponse *)r completionHandler:(void (^)(NSURLSessionResponseDisposition))answer {
    (void)s;
    answer(NSURLSessionResponseCancel); // a live stream would never end
    NSInteger code = [r isKindOfClass:NSHTTPURLResponse.class] ? ((NSHTTPURLResponse *)r).statusCode : 0;
    [self answered:task why:tries_status((int)code)];
}
- (void)URLSession:(NSURLSession *)s task:(NSURLSessionTask *)task didCompleteWithError:(NSError *)error {
    (void)s;
    if (task == _asking) {
        _asking = nil;
        NSArray<void (^)(void)> *waited = _afterAsking;
        _afterAsking = nil;
        for (void (^next)(void) in waited) next();
    }
    if (!error || error.code == NSURLErrorCancelled) return;
    BOOL offline = error.code == NSURLErrorNotConnectedToInternet || error.code == NSURLErrorNetworkConnectionLost;
    [self answered:task why:offline ? TRIES_NO_NETWORK : TRIES_UNAVAILABLE];
}
- (void)answered:(NSURLSessionTask *)task why:(enum tries_why)why {
    if (!_open || task.taskDescription.integerValue != _load) return;
    task.taskDescription = @"";
    [self broke:why];
}

#pragma mark The device around it

/// It sleeps, or the phone's app is behind a locked screen or another app. The phone goes on with the sound alone: iOS ends an app that draws
/// in the background. What is paused, or plays where nothing can go on, lets go of the subscription's only stream while there is time.
- (void)leftThen:(void (^)(void))done {
    if (!_open && !_closing) { done(); return; }
    _behind = stage_behind(YES);
    if (_behind) dispatch_async(_queue, ^{
        self->_dark = YES;
        if (self->_loaded) mpv_set_property_string(self->_mpv, "vid", "no");
    });
    const BOOL mute = _seen && !_audio.count; // nothing of it would be left
    if (!_open || (_behind && !_wantPause && !mute)) {
        [self hold];
        dispatch_async(_queue, ^{ dispatch_async(dispatch_get_main_queue(), done); });
        return;
    }
    [self pause];
    [self rest];
    [self unloadThen:done];
    [self set:"vid" to:@"no"];
}

/// The picture comes back to what played on meanwhile.
- (void)back {
    stage_behind(NO);
    _behind = NO;
    dispatch_async(_queue, ^{
        self->_dark = NO;
        if (!self->_loaded) return;
        mpv_set_property_string(self->_mpv, "vid", "auto");
        [self settle:20]; // the phone may have been turned
    });
}

/// How long the app has to run on behind a locked screen: as long as something plays or opens, and a while for the next episode or channel.
- (void)hold {
    if (!_behind) return;
    if (!_open || [_phase isEqual:@"ended"]) stage_hold(20);
    else stage_hold(_wantPause || [_phase isEqual:@"failed"] ? 0 : INFINITY);
}
@end

static Own *own;

void own_start(AppView *under, void (^post)(uint32_t, NSData *)) { own = [[Own alloc] initUnder:under post:post]; }

void own_order(uint32_t turn, NSData *json) {
    NSDictionary *o = [NSJSONSerialization JSONObjectWithData:json options:0 error:nil];
    if ([o isKindOfClass:NSDictionary.class]) [own order:o turn:turn];
}

void own_measure(NSArray<NSString *> *urls, double seconds) {
    static uint32_t turn = 900000;
    if (!urls.count) { [own order:@{ @"t": @"close" } turn:turn]; note(@"OWN measured"); return; }
    [own order:@{ @"t": @"open", @"url": urls[0] } turn:++turn];
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(seconds * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{
        [own count];
        own_measure([urls subarrayWithRange:NSMakeRange(1, urls.count - 1)], seconds);
    });
}
