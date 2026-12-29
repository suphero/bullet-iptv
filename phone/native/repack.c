#include "repack.h"
#include "source.h"
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/avstring.h>
#include <libavutil/audio_fifo.h>
#include <libavutil/channel_layout.h>
#include <libavutil/opt.h>
#include <libswresample/swresample.h>
#include <libswscale/swscale.h>
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <time.h>

#define PIECE 4.0      // seconds, a film's
#define LIVE_PIECE 2.0 // a channel's: less waiting at the start
#define LEAD 0.25      // the picture's order of decoding may run this far ahead of the order of showing
#define PATIENCE 40.0  // seconds a film waits for a line that is gone
#define AGAIN_MOST 30.0 // seconds a provider may send once more after a break; more than that is another clock
#define AGAIN_WAIT 3.0  // so long they may take to arrive
#define STEADY 20.0     // a channel's line that held for so long was a good one: its next break is a first one again
static const double BREAKS[] = {0.5, 2, 4, 8}; // seconds before a channel is called again; a provider must not be pestered
enum { VIDEO_BASE = 90000 };

struct list { AVPacket **p; int n, cap; };
struct sound { AVCodecContext *dec, *enc; SwrContext *swr; AVAudioFifo *fifo; AVFrame *in, *out; int64_t next; bool on; };
/// A picture the Chromecast cannot show is made anew by the device's own encoder. What comes out waits in `made`.
struct picture { AVCodecContext *dec, *enc; struct SwsContext *sws; AVFrame *in, *out; struct list made; int taken; double key_at, last, step; bool drained, fed; };
struct cue { double from, to; char *text; bool own; char place; /* 1 to 9 as on a number pad; 0 or 2: below in the middle */ }; // own: its own piece has it // on the source's own clock, ready for WebVTT
struct repack {
    char *url, *agent, lang[8]; double shift, shift_before, latest; bool timed, live; AVCodecParameters *first[3]; int sound, words, w; /* the chosen subtitle's stream, or -1 */ struct cue *cues; int cue_n, cue_cap; const atomic_bool *stop;
    struct source *src; AVIOContext *io; bool list; /* a list of other addresses: libav opens those */ bool tv, able, whole; struct { int64_t at; uint8_t is; } marks[64]; int mark_n; uint8_t words_track; /* its number in the file, with the length bit */
    AVFormatContext *in, *mux; int v, a; bool copy_sound;
    struct repack_buf head, *to; bool no_room;
    double *starts, end, base; int count, next; bool based;
    bool line, joining; double from, sound_to, joined; int breaks; // a channel over a network: its line may break, and then the piece that began at `from` is made once more. Sound was given out until `sound_to`
    AVPacket *pending; struct list video, audio; struct sound s; bool recode; struct picture pic; uint8_t *conf; int conf_n; // conf: what the encoder says of itself before the first picture
};

// ---- small things
static bool stopped(const struct repack *r) { return r->stop && atomic_load(r->stop); }
static int asked_to_stop(void *r) { return stopped(r); }
static bool keep(struct list *l, AVPacket *p) {
    if (l->n == l->cap) { int c = l->cap ? l->cap * 2 : 256; AVPacket **q = realloc(l->p, sizeof *q * (size_t)c); if (!q) return false; l->p = q; l->cap = c; }
    AVPacket *k = av_packet_alloc(); if (!k) return false;
    av_packet_move_ref(k, p); l->p[l->n++] = k; return true;
}
static void empty(struct list *l) { for (int i = 0; i < l->n; i++) av_packet_free(&l->p[i]); l->n = 0; }
static double when(const AVFormatContext *c, const AVPacket *p) {
    const int64_t t = p->pts != AV_NOPTS_VALUE ? p->pts : p->dts; return t == AV_NOPTS_VALUE ? NAN : (double)t * av_q2d(c->streams[p->stream_index]->time_base);
}
static bool add(struct repack_buf *t, const void *b, size_t n) {
    if (t->n + n > t->cap) { size_t c = t->n + n + (t->cap ? t->cap / 2 : 0); uint8_t *q = realloc(t->p, c); if (!q) return false; t->p = q; t->cap = c; }
    memcpy(t->p + t->n, b, n); t->n += n; return true;
}
static int collect(void *o, const uint8_t *b, int n) {
    struct repack *r = o; if (!r->to) return n;
    if (!add(r->to, b, (size_t)n)) { r->no_room = true; return AVERROR(ENOMEM); }
    return n;
}

// ---- the source
static int open_source(struct repack *r) {
    avformat_close_input(&r->in); source_avio_free(&r->io); int e = 0;
    if (!r->src && !r->live && !r->list) {
        if (!(r->src = source_open(r->url, r->agent, r->stop, &e))) return e;
        uint8_t b[7]; int n = 0, k; while (n < 7 && (k = source_read(r->src, SOURCE_ANY, n, b + n, 7 - n)) > 0) n += k;
        if ((r->list = n == 7 && !memcmp(b, "#EXTM3U", 7))) { source_close(r->src); r->src = NULL; }
    }
    if (!(r->in = avformat_alloc_context())) return AVERROR(ENOMEM);
    if (r->src && !(r->in->pb = r->io = source_avio(r->src))) { avformat_close_input(&r->in); return AVERROR(ENOMEM); }
    r->in->interrupt_callback = (AVIOInterruptCB){asked_to_stop, r};
    AVDictionary *o = NULL; av_dict_set(&o, "user_agent", r->agent, 0); av_dict_set(&o, "rw_timeout", "10000000", 0);
    av_dict_set(&o, "tls_verify", "0", 0); // no list of trusted authorities is within reach here; the player on the phone does not check either
    e = avformat_open_input(&r->in, r->url, NULL, &o); av_dict_free(&o); if (e < 0) { r->in = NULL; return e; }
    r->in->max_analyze_duration = 3 * AV_TIME_BASE;
    if ((e = avformat_find_stream_info(r->in, NULL)) < 0) { avformat_close_input(&r->in); return e; }
    return 0;
}
static bool says(const AVStream *s, const char *lang) {
    const AVDictionaryEntry *l = av_dict_get(s->metadata, "language", NULL, 0), *t = av_dict_get(s->metadata, "title", NULL, 0);
    if (l && !strncasecmp(l->value, lang, 2)) return true; // "tur" and "tr"
    return t && !strcmp(lang, "tur") && (strcasestr(t->value, "turk") || strstr(t->value, "Türk") || strstr(t->value, "TÜRK"));
}
static bool is_text(const AVStream *s) {
    const enum AVCodecID c = s->codecpar->codec_id;
    return c == AV_CODEC_ID_SUBRIP || c == AV_CODEC_ID_TEXT || c == AV_CODEC_ID_ASS || c == AV_CODEC_ID_SSA || c == AV_CODEC_ID_MOV_TEXT || c == AV_CODEC_ID_WEBVTT;
}
static void only_ours(struct repack *r) { for (unsigned i = 0; i < r->in->nb_streams; i++) r->in->streams[i]->discard = (int)i == r->v || (int)i == r->a || (int)i == r->w ? AVDISCARD_DEFAULT : AVDISCARD_ALL; }
/// Remembers which tracks the film has here, or with `again` checks that it still has them: a provider may answer with something else.
static bool same_tracks(struct repack *r, bool again) {
    const int t[3] = {r->v, r->a, r->w};
    for (int k = 0; k < 3; k++) {
        if (t[k] < 0) continue;
        if (again) { if (!r->in || t[k] >= (int)r->in->nb_streams) return false; const AVCodecParameters *a = r->first[k], *b = r->in->streams[t[k]]->codecpar; if (a->codec_id != b->codec_id || a->width != b->width || a->height != b->height || a->sample_rate != b->sample_rate) return false; }
        else if (!(r->first[k] = avcodec_parameters_alloc()) || avcodec_parameters_copy(r->first[k], r->in->streams[t[k]]->codecpar) < 0) return false;
    }
    only_ours(r); return true;
}
static void choose(struct repack *r) {
    r->a = -1; r->v = av_find_best_stream(r->in, AVMEDIA_TYPE_VIDEO, -1, -1, NULL, 0);
    if (r->v >= 0 && r->in->streams[r->v]->disposition & AV_DISPOSITION_ATTACHED_PIC) r->v = -1;
    for (unsigned i = 0; i < r->in->nb_streams && r->a < 0; i++) if (r->in->streams[i]->codecpar->codec_type == AVMEDIA_TYPE_AUDIO && says(r->in->streams[i], r->lang)) r->a = (int)i;
    if (r->sound >= 0 && r->sound < (int)r->in->nb_streams && r->in->streams[r->sound]->codecpar->codec_type == AVMEDIA_TYPE_AUDIO) r->a = r->sound;
    if (r->a < 0) r->a = av_find_best_stream(r->in, AVMEDIA_TYPE_AUDIO, -1, r->v, NULL, 0);
    r->w = r->words >= 0 && r->words < (int)r->in->nb_streams && is_text(r->in->streams[r->words]) ? r->words : -1;
    if (r->w < 0 && r->words != REPACK_NONE && !(r->a >= 0 && says(r->in->streams[r->a], r->lang)))
        for (unsigned i = 0; i < r->in->nb_streams && r->w < 0; i++) if (is_text(r->in->streams[i]) && says(r->in->streams[i], r->lang)) r->w = (int)i;
}
/// Where the pieces begin, from the film's own table of key frames. Without one the film goes like a channel.
static bool plan(struct repack *r) {
    AVStream *v = r->in->streams[r->v]; if (r->in->duration <= 0 || !r->in->pb || !(r->in->pb->seekable & AVIO_SEEKABLE_NORMAL)) return true;
    av_seek_frame(r->in, r->v, av_rescale_q(AV_TIME_BASE, AV_TIME_BASE_Q, v->time_base), AVSEEK_FLAG_BACKWARD); // Matroska reads its table only at the first jump
    const int n = avformat_index_get_entries_count(v); double *at = malloc(sizeof *at * (size_t)(n + 1)); if (!at) return false;
    int k = 0; const double q = av_q2d(v->time_base); double last = 0;
    for (int i = 0; i < n; i++) {
        const AVIndexEntry *e = avformat_index_get_entry(v, i); if (!(e->flags & AVINDEX_KEYFRAME)) continue;
        last = (double)e->timestamp * q; if (!k || last - at[k - 1] >= PIECE) at[k++] = last;
    }
    r->end = (double)(r->in->duration + (r->in->start_time != AV_NOPTS_VALUE ? r->in->start_time : 0)) / AV_TIME_BASE;
    if (k > 1 && r->end - at[k - 1] < 1) k--; // no tiny last piece
    if (k < 2 || last < r->end / 2) { free(at); av_seek_frame(r->in, -1, 0, AVSEEK_FLAG_BACKWARD); return true; }
    r->starts = at; r->count = k; r->base = at[0]; r->based = true; r->next = -1; return true;
}

// ---- sound
static void sound_close(struct sound *s) {
    avcodec_free_context(&s->dec); avcodec_free_context(&s->enc); swr_free(&s->swr); av_frame_free(&s->in); av_frame_free(&s->out);
    if (s->fifo) av_audio_fifo_free(s->fifo);
    memset(s, 0, sizeof *s);
}
static bool sound_open(struct repack *r) {
    struct sound *s = &r->s; sound_close(s); const AVCodecParameters *c = r->in->streams[r->a]->codecpar;
    const AVCodec *d = avcodec_find_decoder(c->codec_id), *e = avcodec_find_encoder(AV_CODEC_ID_AAC); if (!d || !e) return false;
    if (!(s->dec = avcodec_alloc_context3(d)) || avcodec_parameters_to_context(s->dec, c) < 0) return false;
    s->dec->pkt_timebase = r->in->streams[r->a]->time_base;
    if (avcodec_open2(s->dec, d, NULL) < 0 || !(s->enc = avcodec_alloc_context3(e))) return false;
    s->enc->sample_rate = c->sample_rate == 44100 ? 44100 : 48000; s->enc->sample_fmt = AV_SAMPLE_FMT_FLTP; s->enc->bit_rate = 192000; s->enc->time_base = (AVRational){1, s->enc->sample_rate};
    s->enc->flags |= AV_CODEC_FLAG_GLOBAL_HEADER; av_channel_layout_default(&s->enc->ch_layout, 2);
    if (avcodec_open2(s->enc, e, NULL) < 0) return false;
    return (s->fifo = av_audio_fifo_alloc(AV_SAMPLE_FMT_FLTP, 2, 48000)) && (s->in = av_frame_alloc()) && (s->out = av_frame_alloc());
}
static bool sound_out(struct repack *r) {
    AVPacket *p = av_packet_alloc(); if (!p) return false;
    bool ok = true; while (ok && avcodec_receive_packet(r->s.enc, p) >= 0) ok = keep(&r->audio, p);
    av_packet_free(&p); return ok;
}
static bool sound_silence(struct sound *s, int64_t n);
static bool sound_encode(struct repack *r, bool all) {
    struct sound *s = &r->s; int have;
    if (all && (have = av_audio_fifo_size(s->fifo) % s->enc->frame_size) && !sound_silence(s, s->enc->frame_size - have)) return false; // whole frames only
    while (av_audio_fifo_size(s->fifo) >= s->enc->frame_size) {
        av_frame_unref(s->out); s->out->nb_samples = s->enc->frame_size; s->out->format = AV_SAMPLE_FMT_FLTP; s->out->sample_rate = s->enc->sample_rate;
        if (av_channel_layout_copy(&s->out->ch_layout, &s->enc->ch_layout) < 0 || av_frame_get_buffer(s->out, 0) < 0) return false;
        av_audio_fifo_read(s->fifo, (void **)s->out->data, s->out->nb_samples); s->out->pts = s->next; s->next += s->out->nb_samples;
        if (avcodec_send_frame(s->enc, s->out) < 0 || !sound_out(r)) return false;
    }
    return true;
}
static bool sound_silence(struct sound *s, int64_t n) {
    static const float none[4096]; void *z[2] = {(void *)none, (void *)none};
    for (; n > 0; n -= 4096) if (av_audio_fifo_write(s->fifo, z, (int)FFMIN(n, 4096)) < 0) return false;
    return true;
}
static bool sound_frame(struct repack *r) { // s->in holds what was just decoded
    struct sound *s = &r->s; AVFrame *f = s->in; const int rate = s->enc->sample_rate;
    if (!s->swr && (swr_alloc_set_opts2(&s->swr, &s->enc->ch_layout, AV_SAMPLE_FMT_FLTP, rate, &f->ch_layout, f->format, f->sample_rate, 0, NULL) < 0 || swr_init(s->swr) < 0)) return false;
    if (f->best_effort_timestamp != AV_NOPTS_VALUE) {
        const double t = (double)f->best_effort_timestamp * av_q2d(r->in->streams[r->a]->time_base) - r->base + LEAD; const int64_t want = llround(t * rate);
        if (!s->on) { s->next = want; s->on = true; }
        else {
            const int64_t off = want - (s->next + av_audio_fifo_size(s->fifo) + swr_get_delay(s->swr, rate));
            if (off > rate / 10 && !sound_silence(s, FFMIN(off, 10 * rate))) return false; // a hole stays a hole, so that lips and voice stay together
            if (off < -rate / 10) return true;
        }
    } else if (!s->on) return true;
    const int room = swr_get_out_samples(s->swr, f->nb_samples); uint8_t *b[2] = {0};
    if (av_samples_alloc(b, NULL, 2, room, AV_SAMPLE_FMT_FLTP, 0) < 0) return false;
    const int n = swr_convert(s->swr, b, room, (const uint8_t **)f->extended_data, f->nb_samples); const bool ok = n >= 0 && av_audio_fifo_write(s->fifo, (void **)b, n) >= n;
    av_freep(&b[0]); return ok && sound_encode(r, false);
}
static bool sound_in(struct repack *r, AVPacket *p) {
    if (r->copy_sound) return keep(&r->audio, p);
    if (avcodec_send_packet(r->s.dec, p) < 0) return true; // one broken frame is no reason to stop a film
    while (avcodec_receive_frame(r->s.dec, r->s.in) >= 0) if (!sound_frame(r)) return false;
    return true;
}
static bool sound_end(struct repack *r) {
    if (r->a < 0 || r->copy_sound || !r->s.on) return true;
    return sound_encode(r, true) && avcodec_send_frame(r->s.enc, NULL) >= 0 && sound_out(r);
}

// ---- picture
enum { MOST_PIXELS = 1920 * 1088 * 31 }; // a second: what a phone surely decodes and encodes faster than it is watched
static void picture_close(struct picture *g) {
    avcodec_free_context(&g->dec); avcodec_free_context(&g->enc); sws_freeContext(g->sws); av_frame_free(&g->in); av_frame_free(&g->out);
    empty(&g->made); free(g->made.p); memset(g, 0, sizeof *g);
}
static AVCodecContext *picture_encoder(const AVCodecParameters *c, AVRational shape, double fps) {
    static const char *const by[] = {"h264_videotoolbox", "h264_mediacodec"}; const double small = fmin(1, 1920.0 / c->width);
    for (int i = 0; i < 2; i++) {
        const AVCodec *k = avcodec_find_encoder_by_name(by[i]); if (!k) continue;
        AVCodecContext *e = avcodec_alloc_context3(k); if (!e) return NULL;
        e->width = (int)(c->width * small) & ~1; e->height = (int)(c->height * small) & ~1; e->sample_aspect_ratio = shape; e->pix_fmt = AV_PIX_FMT_NV12;
        e->time_base = (AVRational){1, VIDEO_BASE}; e->framerate = av_d2q(fps, 1001000); e->gop_size = 1000; e->max_b_frames = 0; e->profile = AV_PROFILE_H264_HIGH;
        e->bit_rate = (int64_t)fmin(8e6, fmax(1.5e6, e->width * (double)e->height * fps * 0.14)); if (!i) e->flags |= AV_CODEC_FLAG_GLOBAL_HEADER; // Android's says it with the first picture; asked before, some never answer
        AVDictionary *o = NULL; if (i) av_dict_set(&o, "ndk_codec", "1", 0);
        const int ok = avcodec_open2(e, k, &o); av_dict_free(&o); if (ok >= 0) return e;
        avcodec_free_context(&e);
    }
    return NULL;
}
static int give(struct repack *r, AVCodecContext *e, const AVFrame *f, bool (*take)(struct repack *)) { // an encoder may have to be emptied first
    int k; while ((k = avcodec_send_frame(e, f)) == AVERROR(EAGAIN) && !stopped(r)) { if (take && !take(r)) return AVERROR(ENOMEM); nanosleep(&(struct timespec){0, 2000000}, NULL); }
    return k;
}
/// Encodes grey pictures until the first comes out, and keeps what stands before it.
static bool picture_ask(struct repack *r) {
    struct picture *g = &r->pic; AVCodecContext *e = g->enc; AVFrame *f = av_frame_alloc(); AVPacket *p = av_packet_alloc(); bool ok = false;
    if (f && p) { f->width = e->width; f->height = e->height; f->format = e->pix_fmt; }
    if (f && p && av_frame_get_buffer(f, 0) >= 0) {
        memset(f->data[0], 128, (size_t)f->linesize[0] * (size_t)f->height); memset(f->data[1], 128, (size_t)f->linesize[1] * (size_t)f->height / 2);
        for (int i = 0, n = 0; i < 400 && !ok && !stopped(r); i++) {
            f->pts = llround(n * g->step * VIDEO_BASE); if (n < 60 && avcodec_send_frame(e, f) >= 0) n++;
            if (avcodec_receive_packet(e, p) < 0) { nanosleep(&(struct timespec){0, 5000000}, NULL); continue; }
            int k = 0; while (k + 4 < p->size && !(p->data[k] == 0 && p->data[k + 1] == 0 && p->data[k + 2] == 1 && ((p->data[k + 3] & 31) == 5 || (p->data[k + 3] & 31) == 1))) k++;
            if (k > 0 && p->data[k - 1] == 0) k--;
            if (k > 8 && k + 4 < p->size && (r->conf = av_mallocz((size_t)k + AV_INPUT_BUFFER_PADDING_SIZE))) { memcpy(r->conf, p->data, (size_t)k); r->conf_n = k; ok = true; }
            break;
        }
    }
    av_frame_free(&f); av_packet_free(&p); return ok;
}
static bool picture_open(struct repack *r) {
    struct picture *g = &r->pic; picture_close(g); const AVStream *v = r->in->streams[r->v]; const AVCodecParameters *c = v->codecpar;
    const AVCodec *d = avcodec_find_decoder(c->codec_id); double fps = av_q2d(v->avg_frame_rate); if (!(fps > 1 && fps < 121)) fps = 25;
    if (!d || c->width < 16 || c->height < 16 || c->width * (double)c->height * fps > MOST_PIXELS) return false;
    if (!(g->dec = avcodec_alloc_context3(d)) || avcodec_parameters_to_context(g->dec, c) < 0) return false;
    g->dec->pkt_timebase = v->time_base; g->dec->thread_count = 4; g->step = 1 / fps; g->last = g->key_at = -INFINITY;
    if (avcodec_open2(g->dec, d, NULL) < 0 || !(g->enc = picture_encoder(c, c->sample_aspect_ratio, fps))) return false;
    if (!g->enc->extradata_size && !r->conf) {
        if (!picture_ask(r)) return false;
        avcodec_free_context(&g->enc); if (!(g->enc = picture_encoder(c, c->sample_aspect_ratio, fps))) return false;
    }
    return (g->in = av_frame_alloc()) && (g->out = av_frame_alloc());
}
static bool picture_out(struct repack *r) {
    AVPacket *p = av_packet_alloc(); if (!p) return false;
    bool ok = true; while (ok && avcodec_receive_packet(r->pic.enc, p) >= 0) { av_packet_rescale_ts(p, r->pic.enc->time_base, r->in->streams[r->v]->time_base); p->stream_index = r->v; ok = keep(&r->pic.made, p); }
    av_packet_free(&p); return ok;
}
/// Two half pictures woven into one show teeth where something moves: every line takes from its neighbours.
static bool weave_out(uint8_t *p, int stride, int w, int h) {
    uint8_t *was = malloc((size_t)w * 2); if (!was) return false;
    uint8_t *up = was, *now = was + w; memcpy(up, p, (size_t)w);
    for (int y = 0; y < h; y++, p += stride) {
        const uint8_t *down = y + 1 < h ? p + stride : p; memcpy(now, p, (size_t)w);
        for (int x = 0; x < w; x++) p[x] = (uint8_t)((up[x] + 2 * now[x] + down[x] + 2) >> 2);
        uint8_t *t = up; up = now; now = t;
    }
    free(was); return true;
}
static bool picture_frame(struct repack *r) { // pic.in holds what was just decoded
    struct picture *g = &r->pic; AVFrame *f = g->in, *o = g->out; const int64_t at = f->best_effort_timestamp;
    double t = at == AV_NOPTS_VALUE ? g->last + g->step : (double)at * av_q2d(r->in->streams[r->v]->time_base); if (!isfinite(t)) t = 0;
    if (t <= g->last) t = g->last + g->step / 2; // old files number their pictures badly
    g->last = t;
    if (!(g->sws = sws_getCachedContext(g->sws, f->width, f->height, f->format, g->enc->width, g->enc->height, AV_PIX_FMT_NV12, SWS_FAST_BILINEAR, NULL, NULL, NULL))) return true;
    av_frame_unref(o); o->width = g->enc->width; o->height = g->enc->height; o->format = AV_PIX_FMT_NV12; if (av_frame_get_buffer(o, 0) < 0) return false;
    if (sws_scale(g->sws, (const uint8_t *const *)f->data, f->linesize, 0, f->height, o->data, o->linesize) < 0) return true;
    if (f->flags & AV_FRAME_FLAG_INTERLACED && (!weave_out(o->data[0], o->linesize[0], o->width, o->height) || !weave_out(o->data[1], o->linesize[1], o->width, o->height / 2))) return false;
    o->pts = llround(t * VIDEO_BASE); o->pict_type = AV_PICTURE_TYPE_NONE;
    if (t >= g->key_at) { // every piece begins with a whole picture
        if (g->fed && !strcmp(g->enc->codec->name, "h264_mediacodec")) { // which this one makes only at its own beginning
            const AVCodecParameters *c = r->in->streams[r->v]->codecpar;
            if (give(r, g->enc, NULL, picture_out) < 0 || !picture_out(r)) return false;
            avcodec_free_context(&g->enc); if (!(g->enc = picture_encoder(c, c->sample_aspect_ratio, 1 / g->step))) return false;
        }
        o->pict_type = AV_PICTURE_TYPE_I; o->flags |= AV_FRAME_FLAG_KEY; g->key_at = r->count ? INFINITY : t + LIVE_PIECE;
        for (int i = 0; i < r->count; i++) if (r->starts[i] - 0.01 > t) { g->key_at = r->starts[i] - 0.01; break; }
    } else o->flags &= ~AV_FRAME_FLAG_KEY;
    g->fed = true; return give(r, g->enc, o, picture_out) >= 0 && picture_out(r);
}
static bool picture_in(struct repack *r, const AVPacket *p) {
    if (avcodec_send_packet(r->pic.dec, p) < 0 && p) return true;
    while (avcodec_receive_frame(r->pic.dec, r->pic.in) >= 0) if (!picture_frame(r)) return false;
    return p || (give(r, r->pic.enc, NULL, picture_out) >= 0 && picture_out(r));
}
static double clock_now(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return (double)t.tv_sec + (double)t.tv_nsec / 1e9; }
/// After a break the provider often sends the last seconds once more: they are passed over up to the place where the piece began.
/// If it goes on later, or counts anew, what comes follows at once: a hole in the times would be a standing picture.
static bool joined(struct repack *r, const AVPacket *p, double raw) {
    if (p->stream_index != r->v || !(p->flags & AV_PKT_FLAG_KEY)) return false;
    const double t = raw - r->shift, near = 0.01;
    if (t < r->from - near && t > r->from - AGAIN_MOST && clock_now() < r->joined + AGAIN_WAIT) return false;
    if (fabs(t - r->from) > near) r->shift = raw - r->from;
    r->shift_before = r->shift; r->latest = r->from; r->joining = false; return true;
}
/// A channel may begin to count anew when its provider changes something. What comes after is moved to where it belongs;
/// for a while picture and sound may still come from both sides of the change.
static int read_packet(struct repack *r, AVPacket *p) {
    int e; double raw;
    for (;; av_packet_unref(p)) {
        if ((e = av_read_frame(r->in, p)) < 0) return e;
        raw = when(r->in, p); if (r->joining ? !isnan(raw) && joined(r, p, raw) : true) break;
    }
    if (isnan(raw)) return e;
    if (r->count) { r->latest = fmax(r->latest, raw); return e; }
    const double most = 5;
    if (r->timed && fabs(raw - r->shift - r->latest) > most && p->stream_index != r->w) {
        if (fabs(raw - r->shift_before - r->latest) <= most) { const double s = r->shift; r->shift = r->shift_before; r->shift_before = s; }
        else { r->shift_before = r->shift; r->shift = raw - r->latest - 0.04; }
    }
    if (p->stream_index != r->w) { r->latest = r->timed ? fmax(r->latest, raw - r->shift) : raw; r->timed = true; }
    if (r->shift != 0) { const int64_t by = llround(r->shift / av_q2d(r->in->streams[p->stream_index]->time_base)); if (p->pts != AV_NOPTS_VALUE) p->pts -= by; if (p->dts != AV_NOPTS_VALUE) p->dts -= by; }
    return e;
}
/// The next packet of the picture or the sound, as `av_read_frame` gives it.
static int next_packet(struct repack *r, AVPacket *p) {
    if (!r->recode) return read_packet(r, p);
    for (struct picture *g = &r->pic;;) {
        if (g->taken < g->made.n) { av_packet_move_ref(p, g->made.p[g->taken++]); return 0; }
        empty(&g->made); g->taken = 0; if (g->drained) return AVERROR_EOF;
        const int e = read_packet(r, p); if (e >= 0 && p->stream_index != r->v) return e;
        if (e < 0 && e != AVERROR_EOF) return e;
        g->drained = e < 0; const bool ok = picture_in(r, e < 0 ? NULL : p); av_packet_unref(p); if (!ok) return AVERROR(ENOMEM);
    }
}

// ---- MP4
static void mux_close(struct repack *r) {
    if (!r->mux) return;
    if (r->mux->pb) { av_freep(&r->mux->pb->buffer); avio_context_free(&r->mux->pb); }
    avformat_free_context(r->mux); r->mux = NULL;
}
static bool mux_open(struct repack *r, struct repack_buf *head) {
    mux_close(r); if (avformat_alloc_output_context2(&r->mux, NULL, "mp4", NULL) < 0) return false;
    uint8_t *b = av_malloc(65536); if (!b) return false;
    if (!(r->mux->pb = avio_alloc_context(b, 65536, 1, r, NULL, collect, NULL))) { av_free(b); return false; }
    r->mux->flags |= AVFMT_FLAG_CUSTOM_IO; r->mux->avoid_negative_ts = AVFMT_AVOID_NEG_TS_DISABLED;
    AVStream *v = avformat_new_stream(r->mux, NULL); if (!v || (r->recode ? avcodec_parameters_from_context(v->codecpar, r->pic.enc) : avcodec_parameters_copy(v->codecpar, r->in->streams[r->v]->codecpar)) < 0) return false;
    if (r->recode && r->conf && !v->codecpar->extradata_size) {
        if (!(v->codecpar->extradata = av_mallocz((size_t)r->conf_n + AV_INPUT_BUFFER_PADDING_SIZE))) return false;
        memcpy(v->codecpar->extradata, r->conf, (size_t)r->conf_n); v->codecpar->extradata_size = r->conf_n;
    }
    v->codecpar->codec_tag = 0; v->time_base = (AVRational){1, VIDEO_BASE};
    if (r->a >= 0) {
        AVStream *a = avformat_new_stream(r->mux, NULL); if (!a) return false;
        if ((r->copy_sound ? avcodec_parameters_copy(a->codecpar, r->in->streams[r->a]->codecpar) : avcodec_parameters_from_context(a->codecpar, r->s.enc)) < 0) return false;
        a->codecpar->codec_tag = 0; a->time_base = (AVRational){1, a->codecpar->sample_rate};
    }
    AVDictionary *o = NULL; av_dict_set(&o, "movflags", "+empty_moov+default_base_moof+frag_custom+frag_discont", 0); av_dict_set(&o, "use_editlist", "0", 0);
    r->to = head; const int e = avformat_write_header(r->mux, &o); av_dict_free(&o); avio_flush(r->mux->pb); r->to = NULL; return e >= 0 && !r->no_room;
}
static int by_time(const void *a, const void *b) { const double x = *(const double *)a, y = *(const double *)b; return (x > y) - (x < y); }
/// Writes what was gathered as one piece. A film's table gives no order of decoding for a picture, so it is made from the order of showing.
static bool flush_piece(struct repack *r, struct repack_buf *out, double *last) {
    AVStream *v = r->mux->streams[0]; const int n = r->video.n; bool ok = true; r->to = out;
    double *t = malloc(sizeof *t * (size_t)(n + 1)); if (!t) return false;
    for (int i = 0; i < n; i++) t[i] = when(r->in, r->video.p[i]) - r->base;
    double *show = malloc(sizeof *show * (size_t)(n + 1)); if (!show) { free(t); return false; }
    memcpy(show, t, sizeof *t * (size_t)n); qsort(t, (size_t)n, sizeof *t, by_time);
    const double step = n > 1 ? (t[n - 1] - t[0]) / (n - 1) : 0.04; *last = n ? t[n - 1] + step : 0; const double tick = 1 / av_q2d(v->time_base);
    for (int i = 0; i < n && ok; i++) {
        AVPacket *p = r->video.p[i]; p->stream_index = 0; p->pos = -1;
        p->dts = llround(t[i] * tick); p->pts = llround((show[i] + LEAD) * tick); p->duration = llround((i + 1 < n ? t[i + 1] - t[i] : step) * tick);
        ok = av_write_frame(r->mux, p) >= 0; av_packet_free(&r->video.p[i]);
    }
    free(t); free(show);
    for (int i = 0; i < r->audio.n && ok; i++) {
        AVPacket *p = r->audio.p[i]; const AVRational q = r->mux->streams[1]->time_base;
        if (r->copy_sound) { p->pts = llround((when(r->in, p) - r->base + LEAD) / av_q2d(q)); p->duration = av_rescale_q(p->duration, r->in->streams[r->a]->time_base, q); }
        else av_packet_rescale_ts(p, r->s.enc->time_base, q);
        p->dts = p->pts; p->stream_index = 1; p->pos = -1;
        if (r->line) { // a new encoder begins a little before its first sound
            const double t = (double)p->pts * av_q2d(q) - LEAD + r->base; if (t < r->sound_to - 0.012) continue;
            r->sound_to = t + (double)p->duration * av_q2d(q);
        }
        if (p->pts >= 0) ok = av_write_frame(r->mux, p) >= 0;
    }
    empty(&r->video); empty(&r->audio);
    if (ok) ok = av_write_frame(r->mux, NULL) >= 0; // closes the piece
    avio_flush(r->mux->pb); r->to = NULL; return ok && !r->no_room;
}

// ---- subtitles
static size_t tag(const char *t, size_t n) { // how long the mark-up is that begins here, or 0
    size_t i = 1; if (n > 1 && t[1] == '/') i++;
    if (i + 4 <= n && !strncasecmp(t + i, "font", 4)) i += 4; else if (i < n && strchr("ibusIBUS", t[i])) i++; else return 0;
    if (i >= n || (t[i] != '>' && t[i] != ' ')) return 0;
    while (i < n && t[i] != '>') i++;
    return i < n ? i + 1 : 0;
}
/// Old subtitles are written in Windows' Turkish letters. Three bytes hold any of them.
static char *from_1254(const char *b, size_t n, size_t *out) {
    static const uint16_t high[32] = {0x20AC, 0, 0x201A, 0x192, 0x201E, 0x2026, 0x2020, 0x2021, 0x2C6, 0x2030, 0x160, 0x2039, 0x152, 0, 0, 0, 0, 0x2018, 0x2019, 0x201C, 0x201D, 0x2022, 0x2013, 0x2014, 0x2DC, 0x2122, 0x161, 0x203A, 0x153, 0, 0, 0x178};
    char *o = malloc(n * 3 + 1); size_t k = 0; if (!o) return NULL;
    for (size_t i = 0; i < n; i++) {
        uint32_t c = (uint8_t)b[i]; if (c >= 0x80 && c < 0xA0) c = high[c - 0x80] ? high[c - 0x80] : '?';
        else if (c == 0xD0) c = 0x11E; else if (c == 0xDD) c = 0x130; else if (c == 0xDE) c = 0x15E; else if (c == 0xF0) c = 0x11F; else if (c == 0xFD) c = 0x131; else if (c == 0xFE) c = 0x15F;
        if (c < 0x80) o[k++] = (char)c;
        else if (c < 0x800) { o[k++] = (char)(0xC0 | c >> 6); o[k++] = (char)(0x80 | (c & 63)); }
        else { o[k++] = (char)(0xE0 | c >> 12); o[k++] = (char)(0x80 | (c >> 6 & 63)); o[k++] = (char)(0x80 | (c & 63)); }
    }
    *out = k; return o;
}
static bool is_utf8(const char *t, size_t n) { const uint8_t *q = (const uint8_t *)t, *e = q + n; int32_t c; while (q < e) if (av_utf8_decode(&c, &q, e, 0) < 0) return false; return true; }
/// The bare words of one subtitle, as WebVTT wants them: no mark-up, no empty line inside. NULL: nothing to read.
static char *bare(enum AVCodecID c, const uint8_t *b, size_t n);
static char *bare_any(enum AVCodecID c, const uint8_t *b, size_t n) {
    if (c == AV_CODEC_ID_MOV_TEXT || is_utf8((const char *)b, n)) return bare(c, b, n);
    size_t k; char *t = from_1254((const char *)b, n, &k); if (!t) return NULL;
    char *o = bare(c, (const uint8_t *)t, k); free(t); return o;
}
static char *bare(enum AVCodecID c, const uint8_t *b, size_t n) {
    const char *t = (const char *)b; const bool ass = c == AV_CODEC_ID_ASS || c == AV_CODEC_ID_SSA;
    if (c == AV_CODEC_ID_MOV_TEXT) { if (n < 2) return NULL; const size_t k = (size_t)b[0] << 8 | b[1]; t += 2; n = k < n - 2 ? k : n - 2; }
    if (ass) for (int k = 0; k < 8; k++) { const char *q = memchr(t, ',', n); if (!q) return NULL; n -= (size_t)(q + 1 - t); t = q + 1; }
    char *o = malloc(n * 5 + 1); size_t k = 0; if (!o) return NULL;
    for (size_t i = 0; i < n && t[i]; i++) {
        const char h = t[i], h2 = i + 1 < n ? t[i + 1] : 0; size_t skip = 0; const char *put = NULL;
        if (h == '{' && (ass || h2 == '\\')) {
            const char *q = memchr(t + i, '}', n - i); if (q) skip = (size_t)(q + 1 - (t + i));
            if (ass) for (size_t j = i; j + 2 < i + skip; j++) if (t[j] == '\\' && t[j + 1] == 'p' && t[j + 2] >= '1' && t[j + 2] <= '9') { free(o); return NULL; } // a drawing
        } else if (h == '<') skip = tag(t + i, n - i);
        if (skip) { i += skip - 1; continue; }
        if (h == '\r') continue;
        if (ass && h == '\\' && (h2 == 'N' || h2 == 'n')) { put = "\n"; i++; } else if (ass && h == '\\' && h2 == 'h') { put = " "; i++; }
        else if (h == '\n') put = "\n"; else if (h == '&') put = "&amp;"; else if (h == '<') put = "&lt;"; else if (h == '>') put = "&gt;";
        if (put && *put == '\n') { while (k && o[k - 1] == ' ') k--; if (!k || o[k - 1] == '\n') continue; }
        if (put) { const size_t l = strlen(put); memcpy(o + k, put, l); k += l; } else o[k++] = h;
    }
    while (k && (o[k - 1] == '\n' || o[k - 1] == ' ')) k--;
    o[k] = 0; if (!k) { free(o); return NULL; }
    return o;
}
/// Where the words want to stand: {\an8} is above in the middle. The first one counts, as in ASS.
static char place_of(const uint8_t *b, size_t n) {
    for (size_t i = 0; i + 6 <= n; i++) if (!memcmp(b + i, "{\\an", 4) && b[i + 4] >= '1' && b[i + 4] <= '9' && (b[i + 5] == '}' || b[i + 5] == '\\')) return (char)(b[i + 4] - '0');
    return 0;
}
static void words_in(struct repack *r, const AVPacket *p, double t) {
    const AVStream *s = r->in->streams[r->w]; double l = (double)p->duration * av_q2d(s->time_base); if (!(l > 0 && l < 60)) l = 4;
    char *x = bare_any(s->codecpar->codec_id, p->data, (size_t)p->size); if (!x) return;
    int k = r->cue_n; while (k && r->cues[k - 1].from > t) k--;
    for (int j = k; j && r->cues[j - 1].from == t; j--) if (!strcmp(r->cues[j - 1].text, x)) { free(x); return; } // read before
    if (r->cue_n == r->cue_cap) { const int c = r->cue_cap * 2 + 64; struct cue *q = realloc(r->cues, sizeof *q * (size_t)c); if (!q) { free(x); return; } r->cues = q; r->cue_cap = c; }
    memmove(r->cues + k + 1, r->cues + k, sizeof *r->cues * (size_t)(r->cue_n++ - k)); r->cues[k] = (struct cue){t, t + l, x, false, place_of(p->data, (size_t)p->size)};
}

// ---- pieces
static bool jump(struct repack *r, int i) {
    av_packet_unref(r->pending); empty(&r->video); empty(&r->audio);
    AVStream *v = r->in->streams[r->v];
    if (r->count && av_seek_frame(r->in, r->v, llround(r->starts[i] / av_q2d(v->time_base)), AVSEEK_FLAG_BACKWARD) < 0) return false;
    if ((r->a >= 0 && !r->copy_sound && !sound_open(r)) || (r->recode && !picture_open(r))) return false;
    return mux_open(r, NULL);
}
/// The film was read to its end, and not only until the line fell silent. Its length may be that of a longer sound.
static bool at_the_end(const struct repack *r, double last) {
    if (fmax(last, r->latest) >= r->end - 10) return true;
    AVIOContext *b = r->in->pb; if (!b || (b->error < 0 && b->error != AVERROR_EOF)) return false;
    const int64_t all = avio_size(b); return all > 0 && avio_tell(b) >= all - all / 200;
}
/// 1 piece, 0 end, -1 failed (try again), -2 no use trying.
static int gather(struct repack *r, int i, struct repack_buf *out, double *seconds) {
    const bool whole = r->count > 0; const double from = whole ? r->starts[i] - 0.01 : r->joining ? r->from - 0.01 : 0, heard = r->joining && r->sound_to > -INFINITY ? r->sound_to - 0.04 : from, to = whole && i + 1 < r->count ? r->starts[i + 1] - 0.01 : INFINITY;
    if (!r->in) return -1; // it could not be opened again yet
    const bool jumped = whole ? r->next != i : r->joining; if (jumped && !jump(r, i)) return -1;
    AVPacket *p = av_packet_alloc(); if (!p) return -2;
    double began = NAN; int got = 1; bool cut = false;
    if (r->pending->data) { av_packet_move_ref(p, r->pending); goto have; }
    while ((got = next_packet(r, p)) >= 0) {
        have:;
        const double t = when(r->in, p); const bool key = p->flags & AV_PKT_FLAG_KEY;
        if (!isnan(t) && p->stream_index == r->w && p->size > 0) words_in(r, p, t);
        if (isnan(t) || (p->stream_index != r->v && p->stream_index != r->a)) { av_packet_unref(p); continue; }
        if (p->stream_index == r->v) {
            if (isnan(began)) {
                if (!key || t < from) { av_packet_unref(p); continue; }
                began = t; if (r->line) r->from = t; if (!r->based) { r->base = t; r->based = true; }
            } else if (key && (whole ? t >= to : t - began >= LIVE_PIECE)) { av_packet_move_ref(r->pending, p); cut = true; *seconds = t - began; break; }
            else if (jumped && t < began) { av_packet_unref(p); continue; } // leans on pictures that were jumped over
            if (!keep(&r->video, p)) { av_packet_free(&p); return -2; }
        } else {
            const bool early = whole || jumped ? jumped && t < heard : !r->based || t < r->base;
            if (!early && !sound_in(r, p)) { av_packet_free(&p); return -2; }
            av_packet_unref(p);
        }
    }
    av_packet_free(&p); double last;
    if (!cut) {
        if (stopped(r)) return -2;
        if (got != AVERROR_EOF || r->line) return -1; // a channel has no end, only a line that broke
        if (!r->video.n) return whole ? -1 : 0;
        if (!sound_end(r)) return -2;
    }
    if (!flush_piece(r, out, &last)) return -2;
    if (!cut) { if (whole && (i + 1 < r->count || !at_the_end(r, last + r->base))) return -1; *seconds = last + r->base - began; } // the line fell silent long before the end
    return 1;
}
int repack_piece(struct repack *r, int i, struct repack_buf *out, double *seconds) {
    if (r->count && (i < 0 || i >= r->count)) return 0;
    double since = 0;
    for (int k = 0;; k++) {
        out->n = 0; const int g = gather(r, i, out, seconds);
        if (g >= 0) { r->next = i + 1; return g; }
        r->next = -1; const double now = clock_now(); if (!k) since = now; // from when it failed: noticing may take long
        if (g == -2) return -1;
        double wait = k < 5 ? 0.5 * (k + 1) : 2.5;
        if (r->line) {
            if (now > r->joined + STEADY) r->breaks = 0;
            if (r->breaks == sizeof BREAKS / sizeof *BREAKS) return -1;
            wait = BREAKS[r->breaks++]; avformat_close_input(&r->in); // most subscriptions allow one line only, and this one is of no use any more
        } else if (!r->count || now - since > PATIENCE) return -1;
        for (int w = 0; w < (int)(wait * 10); w++) { if (stopped(r)) return -1; nanosleep(&(struct timespec){0, 100000000}, NULL); }
        if (open_source(r) >= 0 && !same_tracks(r, true)) avformat_close_input(&r->in); // the table of pieces stays as it was
        r->joining = r->line; r->joined = clock_now();
    }
}

// ---- a film as it is
// Matroska names its tracks at the beginning, each in an element called AE. Called EC it is an empty space of the same length,
// and nobody sees that track any more: one byte changes and all the places in the film stay where they are.
static bool element(const uint8_t *b, size_t n, size_t *at, uint32_t *id, uint64_t *size) {
    size_t i = *at; if (i >= n || b[i] < 0x10) return false;
    int k = __builtin_clz((unsigned)b[i]) - 23; if (i + (size_t)k >= n) return false;
    for (*id = 0; k--;) *id = *id << 8 | b[i++];
    if (!b[i]) return false;
    k = __builtin_clz((unsigned)b[i]) - 23; if (i + (size_t)k > n) return false;
    *size = b[i++] & (0xFFu >> k); while (--k) *size = *size << 8 | b[i++];
    *at = i; return true;
}
static bool mark(struct repack *r, size_t at, uint8_t is) { if (r->mark_n == 64) return false; r->marks[r->mark_n].at = (int64_t)at; r->marks[r->mark_n++].is = is; return true; }
/// Finds what has to be changed so that only the chosen sound and words are left. False: this film is not as expected.
static bool only_chosen(struct repack *r, const uint8_t *b, size_t n) {
    size_t i = 0; uint32_t id; uint64_t size; r->mark_n = 0;
    if (!element(b, n, &i, &id, &size) || id != 0x1A45DFA3 || size > n - i) return false;
    i += size; if (!element(b, n, &i, &id, &size) || id != 0x18538067) return false;
    while (element(b, n, &i, &id, &size) && id != 0x1654AE6B) { if (size > n - i) return false; i += size; }
    if (id != 0x1654AE6B || size > n - i) return false;
    const size_t end = i + size; unsigned track = 0;
    while (i < end) {
        const size_t from = i; if (!element(b, end, &i, &id, &size) || size > end - i) return false;
        const size_t to = i + size; if (id == 0xBF) { if (!mark(r, from, 0xEC)) return false; } // a sum over all of it, which would be wrong now
        if (id != 0xAE) { i = to; continue; }
        unsigned kind = 0; size_t shown = 0; uint8_t number = 0;
        while (i < to) {
            const size_t sub = i; if (!element(b, to, &i, &id, &size) || size > to - i) return false;
            if (id == 0x83 && size == 1) kind = b[i];
            if (id == 0x88 && size == 1) shown = i;
            if (id == 0xD7 && size == 1 && b[i] < 127) number = (uint8_t)(0x80 | b[i]);
            if (id == 0xBF && !mark(r, sub, 0xEC)) return false;
            i += size;
        }
        if (kind != 1 && kind != 2 && kind != 17) { if (!mark(r, from, 0xEC)) return false; continue; }
        const enum AVMediaType want = kind == 1 ? AVMEDIA_TYPE_VIDEO : kind == 2 ? AVMEDIA_TYPE_AUDIO : AVMEDIA_TYPE_SUBTITLE; const int k = (int)track++;
        if (k >= (int)r->in->nb_streams || r->in->streams[k]->codecpar->codec_type != want) return false; // libav counts them the same way
        if (k != r->v && k != r->a && k != r->w) { if (!mark(r, from, 0xEC)) return false; }
        else { if (shown && b[shown] != 1 && !mark(r, shown, 1)) return false; if (k == r->w) r->words_track = number; }
    }
    return (int)track > r->v && (int)track > r->a && (int)track > r->w;
}
static void as_it_is(struct repack *r) {
    if (!r->src || !source_size(r->src) || !r->count || r->recode || !strstr(r->in->iformat->name, "matroska")) return;
    const AVCodecParameters *v = r->in->streams[r->v]->codecpar; if (v->width > 1920 || v->height > 1088) return;
    if (r->a >= 0) { const enum AVCodecID c = r->in->streams[r->a]->codecpar->codec_id; if (c != AV_CODEC_ID_AAC && c != AV_CODEC_ID_AC3 && c != AV_CODEC_ID_EAC3 && c != AV_CODEC_ID_MP3 && c != AV_CODEC_ID_MP2) return; }
    enum { MOST = 1 << 20 }; uint8_t *b = malloc(MOST); int n = 0, k; if (!b) return;
    while (n < MOST && (k = source_read(r->src, SOURCE_KEPT, n, b + n, MOST - n)) > 0) n += k;
    r->able = only_chosen(r, b, (size_t)n); free(b);
    r->whole = r->able && r->w >= 0 && r->in->streams[r->w]->codecpar->codec_id == AV_CODEC_ID_SUBRIP;
    if (r->whole) source_finish(r->src); // the TV looks at the table at the end too
}
bool repack_whole(const struct repack *r) { return r->whole; }
long long repack_size(const struct repack *r) { return r->src ? source_size(r->src) : 0; }
void repack_turn(struct repack *r, int turn) { if (r->src) source_turn(r->src, turn); }
int repack_read(struct repack *r, int turn, long long at, uint8_t *to, int most) {
    const int n = source_read(r->src, turn, at, to, most);
    for (int i = 0; i < r->mark_n && n > 0; i++) if (r->marks[i].at >= at && r->marks[i].at < at + n) to[r->marks[i].at - at] = r->marks[i].is;
    return n;
}
enum { WORDS_MOST = 4000 };
/// The words that begin at b[0] with their element: how long all of it is and where the text begins. 0: something else. -1: it goes on after `n`.
static int words_at(const struct repack *r, const uint8_t *b, size_t n, size_t *text) {
    size_t i = 0; uint32_t id; uint64_t size; if (n < 12 && n > 0) { if (n > 1 && b[1] < 0x40) return 0; return -1; }
    if (!element(b, n, &i, &id, &size) || size < 5 || size > WORDS_MOST || b[i] != r->words_track || b[i + 3] & 0x7F) return 0;
    const size_t all = i + size, have = all < n ? all : n; *text = i + 4;
    for (size_t k = *text; k < have; k++) if (b[k] < 32 && b[k] != '\n' && b[k] != '\r' && b[k] != '\t') return 0;
    if (all > n) return -1;
    return is_utf8((const char *)b + *text, all - *text) ? (int)all : 0;
}
size_t repack_clean(const struct repack *r, uint8_t *b, size_t n, bool last) {
    for (size_t i = 0; r->words_track && i < n; i++) {
        const size_t left = n - i; if (b[i] == 0x1F && left < 14 && !last && !memcmp(b + i, "\x1F\x43\xB6\x75", left < 4 ? left : 4)) return i;
        if (b[i] == 0x1F && left >= 14 && !memcmp(b + i, "\x1F\x43\xB6\x75", 4)) { size_t k = i; uint32_t id; uint64_t size; if (element(b, n, &k, &id, &size) && k + 1 < n && b[k] == 0xBF && b[k + 1] == 0x84) b[k] = 0xEC; } // the sum over a part of the film
        if (b[i] != 0xA1 && b[i] != 0xA3) continue;
        size_t text; const int all = words_at(r, b + i, n - i, &text); if (!all) continue;
        if (all < 0) { if (last) continue; return i; }
        uint8_t *t = b + i + text; const size_t had = (size_t)all - text; size_t k = 0;
        for (size_t j = 0; j < had; j++) { const uint8_t *e = t[j] == '{' && j + 1 < had && t[j + 1] == '\\' ? memchr(t + j, '}', had - j) : NULL; if (e) j = (size_t)(e - t); else t[k++] = t[j]; }
        if (!k && had) t[k++] = ' ';
        const size_t less = had - k; if (less < 2) { i += (size_t)all - 1; continue; } // a command has four letters at least
        const size_t wide = text - 5; uint64_t size = 4 + k; for (size_t w = wide; w--; size >>= 8) b[i + 1 + w] = (uint8_t)size;
        b[i + 1] |= (uint8_t)(0x80 >> (wide - 1));
        uint8_t *v = t + k; v[0] = 0xEC; if (less < 129) v[1] = (uint8_t)(0x80 | (less - 2)); else { v[1] = (uint8_t)(0x40 | (less - 3) >> 8); v[2] = (uint8_t)(less - 3); }
        i += (size_t)all - 1;
    }
    return n;
}

// ---- outside
static const char *reason(int e) {
    if (e == AVERROR(ENOENT) || e == AVERROR_HTTP_NOT_FOUND) return "not_found";
    if (e == AVERROR(ENOMEM)) return "no_memory";
    if (e == AVERROR_HTTP_UNAUTHORIZED || e == AVERROR_HTTP_FORBIDDEN || e == AVERROR_HTTP_BAD_REQUEST || e == AVERROR_HTTP_OTHER_4XX) return "refused";
    return "unreachable";
}
struct repack *repack_open(const char *url, const char *agent, struct repack_want want, const atomic_bool *stop, char why[24]) {
    struct repack *r = calloc(1, sizeof *r); const char *bad = "no_memory"; if (!r) { strcpy(why, bad); return NULL; }
    r->url = strdup(url); r->agent = strdup(agent); snprintf(r->lang, sizeof r->lang, "%s", want.lang); r->sound = want.sound; r->words = want.words; r->live = want.live; r->tv = want.tv; r->stop = stop; r->a = r->v = r->w = -1; r->pending = av_packet_alloc();
    if (!r->url || !r->agent || !r->pending) goto no;
    const int e = open_source(r); if (e < 0) { bad = reason(e); goto no; }
    choose(r); if (r->v < 0) { bad = "no_video"; goto no; }
    const AVCodecParameters *c = r->in->streams[r->v]->codecpar;
    if (c->codec_id != AV_CODEC_ID_H264 || c->profile == AV_PROFILE_H264_HIGH_10 || c->profile == AV_PROFILE_H264_HIGH_422 || c->field_order > AV_FIELD_PROGRESSIVE || (c->video_delay && !strcmp(r->in->iformat->name, "avi"))) { r->recode = true; if (!picture_open(r)) { bad = "video_format"; goto no; } }
    if (r->a >= 0) {
        const AVCodecParameters *s = r->in->streams[r->a]->codecpar; r->copy_sound = s->codec_id == AV_CODEC_ID_AAC && s->extradata_size && s->ch_layout.nb_channels <= 2;
        if (!r->copy_sound && !sound_open(r)) {
            const int first = r->a; for (r->a = 0; r->a < (int)r->in->nb_streams; r->a++) if (r->a != first && r->in->streams[r->a]->codecpar->codec_type == AVMEDIA_TYPE_AUDIO && sound_open(r)) break;
            if (r->a == (int)r->in->nb_streams) { sound_close(&r->s); r->a = -1; } // better a silent film than none
        }
    }
    if (!same_tracks(r, false) || !plan(r) || (r->live = r->live && !r->count, false) || !mux_open(r, &r->head)) goto no;
    r->line = r->live && !strncmp(r->url, "http", 4); r->joined = clock_now(); r->sound_to = -INFINITY;
    if (r->tv) { as_it_is(r); if (!r->whole) r->w = -1; }
    return r;
no: strcpy(why, bad); repack_close(r); return NULL;
}
int repack_count(const struct repack *r) { return r->count; }
bool repack_live(const struct repack *r) { return r->live; }
double repack_start(const struct repack *r, int i) { return r->starts[i] - r->starts[0]; }
double repack_seconds(const struct repack *r, int i) { return (i + 1 < r->count ? r->starts[i + 1] : r->end) - r->starts[i]; }
long long repack_bytes(const struct repack *r) {
    const double long_ = r->count ? r->end - r->starts[0] : 0; const int64_t all = r->in && r->in->pb ? avio_size(r->in->pb) : 0;
    const double picture = r->recode ? 1.5e6 * long_ : all > 0 ? (double)all : 2.5e6 * long_; // its encoder keeps under 8 Mbit/s; without a size, a very rich film
    return llround(picture * 1.25 + 60e3 * long_);
}
int repack_head(struct repack *r, struct repack_buf *out) { if (!(out->p = malloc(r->head.n))) return -1; memcpy(out->p, r->head.p, r->head.n); out->n = out->cap = r->head.n; return 1; }
void repack_tracks(const struct repack *r, struct repack_buf *out) {
    for (unsigned i = 0; i < r->in->nb_streams; i++) {
        const AVStream *s = r->in->streams[i]; const bool a = s->codecpar->codec_type == AVMEDIA_TYPE_AUDIO; if (!a && (r->tv ? !r->able || s->codecpar->codec_id != AV_CODEC_ID_SUBRIP : !is_text(s))) continue;
        const AVDictionaryEntry *l = av_dict_get(s->metadata, "language", NULL, 0), *t = av_dict_get(s->metadata, "title", NULL, 0); char x[320];
        snprintf(x, sizeof x, "%c\t%u\t%.15s\t%.250s", a ? 'a' : 's', i, l ? l->value : "", t ? t->value : "");
        int tabs = 0; for (char *q = x; *q; q++) if (*q == '\n' || *q == '\r' || (*q == '\t' && ++tabs > 3)) *q = ' ';
        for (uint8_t *q = (uint8_t *)x; *q;) { const uint8_t *e = q; int32_t c; if (av_utf8_decode(&c, &e, q + strnlen((char *)q, 4), 0) < 0) *q++ = '?'; else q = (uint8_t *)e; } // the name may be cut or broken
        const char *on = (int)i == (a ? r->a : r->w) ? "\t1\n" : "\t0\n"; if (!add(out, x, strlen(x)) || !add(out, on, 3)) return;
    }
}
bool repack_has_words(const struct repack *r) { return r->w >= 0 && r->count && !r->tv; }
void repack_words(struct repack *r, int i, struct repack_buf *out) {
    add(out, "WEBVTT\n\n", 8); if (!r->count || i < 0 || i >= r->count) return;
    const double from = i ? r->starts[i] : -INFINITY, to = i + 1 < r->count ? r->starts[i + 1] : INFINITY;
    for (int k = 0; k < r->cue_n; k++) {
        struct cue *c = r->cues + k; const bool own = c->from >= from && c->from < to;
        if (!own && (c->own || c->from >= to || c->to <= from)) continue; // it began before this piece, but was read too late for its own or jumped over
        if (own) c->own = true;
        long long a = llround((c->from - r->base + LEAD) * 1e3), b = llround((c->to - r->base + LEAD) * 1e3); if (a < 0) a = 0; char x[96];
        const char *row = c->place > 6 ? " line:0" : c->place > 3 ? " line:50%" : "", *side = !c->place || c->place % 3 == 2 ? "" : c->place % 3 ? " position:5% align:start" : " position:95% align:end";
        const int n = snprintf(x, sizeof x, "%02lld:%02lld:%02lld.%03lld --> %02lld:%02lld:%02lld.%03lld%s%s\n", a / 3600000, a / 60000 % 60, a / 1000 % 60, a % 1000, b / 3600000, b / 60000 % 60, b / 1000 % 60, b % 1000, row, side);
        if (!add(out, x, (size_t)n) || !add(out, c->text, strlen(c->text)) || !add(out, "\n\n", 2)) return;
    }
}
void repack_codecs(const struct repack *r, char out[40]) {
    int v[3] = {0x64, 0, 0x28}; const uint8_t *b = r->head.p; // what stands in the head's own avcC box
    for (size_t i = 0; i + 8 < r->head.n; i++) if (!memcmp(b + i, "avcC", 4)) { for (int k = 0; k < 3; k++) v[k] = b[i + 5 + (size_t)k]; break; }
    snprintf(out, 40, "avc1.%02x%02x%02x%s", v[0], v[1], v[2], r->a >= 0 ? ",mp4a.40.2" : "");
}
void repack_close(struct repack *r) {
    if (!r) return;
    for (int i = 0; i < r->cue_n; i++) free(r->cues[i].text);
    free(r->cues); for (int k = 0; k < 3; k++) avcodec_parameters_free(&r->first[k]);
    mux_close(r); sound_close(&r->s); picture_close(&r->pic); av_freep(&r->conf); empty(&r->video); empty(&r->audio); free(r->video.p); free(r->audio.p); av_packet_free(&r->pending);
    avformat_close_input(&r->in); source_avio_free(&r->io); source_close(r->src); free(r->starts); free(r->head.p); free(r->url); free(r->agent); free(r);
}
