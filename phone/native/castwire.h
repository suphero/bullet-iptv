// The Chromecast's messages: a length, then one small protobuf (CastMessage). No memory is taken.
#pragma once
#include <stddef.h>
#include <stdint.h>
struct cast_msg { const char *src, *ns, *body; size_t src_len, ns_len, body_len; }; // point into the bytes given to cast_unpack
/// Bytes written, or 0 when `cap` is too small.
size_t cast_pack(const char *ns, const char *dst, const char *json, uint8_t *out, size_t cap);
/// 1: a whole message, `used` bytes long. 0: more is needed. -1: broken, hang up.
int cast_unpack(const uint8_t *in, size_t n, struct cast_msg *m, size_t *used);
