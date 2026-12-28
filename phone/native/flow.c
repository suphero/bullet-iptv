#include "flow.h"
#include <libavcodec/bsf.h>
#include <libavformat/avformat.h>
#include <libavutil/opt.h>
#include <math.h>

struct ends { int (*read)(void *, uint8_t *, int); bool (*write)(void *, const uint8_t *, int); void *o; bool shut; };
static int take(void *e, uint8_t *b, int n) { struct ends *x = e; const int k = x->read(x->o, b, n); return k > 0 ? k : AVERROR_EOF; }
static int give(void *e, const uint8_t *b, int n) { struct ends *x = e; if (!x->shut && !x->write(x->o, b, n)) x->shut = true; return x->shut ? AVERROR(EPIPE) : n; }

/// The muxer looks at the first bytes to see whether a picture has to be written the way of a broadcast. A film whose
/// pictures begin with a unit of one byte deceives it, and then a TV waits for ever. So it is done here, always.
static AVBSFContext *as_broadcast(const AVStream *s) {
    const AVCodecParameters *c = s->codecpar; if (c->codec_id != AV_CODEC_ID_H264 || c->extradata_size < 7 || c->extradata[0] != 1) return NULL;
    const AVBitStreamFilter *f = av_bsf_get_by_name("h264_mp4toannexb"); AVBSFContext *b = NULL; if (!f || av_bsf_alloc(f, &b) < 0) return NULL;
    b->time_base_in = s->time_base; if (avcodec_parameters_copy(b->par_in, c) < 0 || av_bsf_init(b) < 0) av_bsf_free(&b);
    return b;
}
bool flow_run(int (*read)(void *, uint8_t *, int), bool (*write)(void *, const uint8_t *, int), void *o, bool ts, double shift) {
    enum { SIZE = 1 << 16 }; struct ends e = {read, write, o, false}; bool ok = false, begun = false; AVBSFContext *plain = NULL; int picture = -1;
    AVFormatContext *in = avformat_alloc_context(), *out = NULL; AVPacket *p = av_packet_alloc(); uint8_t *a = av_malloc(SIZE), *b = av_malloc(SIZE);
    AVIOContext *from = a ? avio_alloc_context(a, SIZE, 0, &e, take, NULL, NULL) : NULL, *to = b ? avio_alloc_context(b, SIZE, 1, &e, NULL, give, NULL) : NULL;
    if (!in || !p || !from || !to || avformat_alloc_output_context2(&out, NULL, ts ? "mpegts" : "matroska", NULL) < 0) { avformat_free_context(in); goto end; }
    from->seekable = to->seekable = 0; in->pb = from; in->flags |= AVFMT_FLAG_CUSTOM_IO;
    if (avformat_open_input(&in, NULL, av_find_input_format("mp4"), NULL) < 0) goto end; // frees `in` itself
    for (unsigned i = 0; i < in->nb_streams; i++) {
        AVStream *s = avformat_new_stream(out, NULL); if (!s || avcodec_parameters_copy(s->codecpar, in->streams[i]->codecpar) < 0) goto end;
        s->codecpar->codec_tag = 0; s->time_base = in->streams[i]->time_base;
        if (ts && !plain && (plain = as_broadcast(s))) { picture = (int)i; if (avcodec_parameters_copy(s->codecpar, plain->par_out) < 0) goto end; }
    }
    out->pb = to; out->flags |= AVFMT_FLAG_CUSTOM_IO | AVFMT_FLAG_FLUSH_PACKETS; out->avoid_negative_ts = isnan(shift) ? AVFMT_AVOID_NEG_TS_MAKE_ZERO : AVFMT_AVOID_NEG_TS_DISABLED;
    if (!ts) { av_opt_set(out->priv_data, "live", "1", 0); av_opt_set(out->priv_data, "cluster_time_limit", "500", 0); }
    if (avformat_write_header(out, NULL) < 0) goto end;
    begun = true; int r;
    while (!e.shut && (r = av_read_frame(in, p)) >= 0) {
        const int i = p->stream_index; if (i == picture && (av_bsf_send_packet(plain, p) < 0 || av_bsf_receive_packet(plain, p) < 0)) { av_packet_unref(p); continue; }
        av_packet_rescale_ts(p, in->streams[i]->time_base, out->streams[i]->time_base); p->pos = -1;
        if (!isnan(shift)) { const int64_t d = llround(shift / av_q2d(out->streams[i]->time_base)); if (p->pts != AV_NOPTS_VALUE) p->pts += d; if (p->dts != AV_NOPTS_VALUE) p->dts += d; }
        if (av_interleaved_write_frame(out, p) < 0) break;
    }
    ok = e.shut || r == AVERROR_EOF;
end:
    if (begun) av_write_trailer(out);
    av_bsf_free(&plain); if (in) avformat_close_input(&in);
    if (out) { out->pb = NULL; avformat_free_context(out); }
    if (from) av_freep(&from->buffer); else av_free(a);
    if (to) av_freep(&to->buffer); else av_free(b);
    avio_context_free(&from); avio_context_free(&to); av_packet_free(&p); return ok;
}
