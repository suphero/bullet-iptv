// Takes the app's orders for the server here and tells what became of them. One thread does it all, in order.
#pragma once
#include <stddef.h>
#include <stdint.h>
/// For the stream `turn`: "served\nhttp://…/\nLENGTH\nWORDS\n" and the lines of repack_tracks ("MS.mkv" goes behind the address, or "m.m3u8" when WORDS is 1: subtitles come with it), "from\nMS" when a reader began there, "all" when one got it to its end,
/// "broke\nwhy" or "dropped". Times are in milliseconds. Called on the desk's thread.
typedef void (*desk_says)(uint32_t turn, const char *text);
void desk_open(desk_says says);
/// The Chromecast's address, or "" while another one is being called. A stream waits until it is known.
void desk_guest(const char *ip);
/// "open\nADDRESS\nSOUND\nWORDS\nLIVE" (numbers as in repack_want, they may be left out) or "drop". Returns at once.
void desk_order(uint32_t turn, const char *body, size_t n);
/// A JPEG for the time between two streams, copied: "slide\nADDRESS" comes for `n`. The two latest are kept. While a stream is open, or without a guest, nothing comes.
void desk_picture(uint32_t n, const uint8_t *jpeg, size_t size);
