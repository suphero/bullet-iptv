// An address and the headers behind it. As in the box's AddressTest.kt.
#undef NDEBUG
#include <assert.h>
#include <stdio.h>
#include "address.h"

static void is(const char *text, const char *url, const char *want) { // `want`: "Name: value" and a line end for each
    struct address *a = address_of(text); char all[2048] = ""; assert(a);
    for (int i = 0; i < a->n; i++) { strcat(all, a->said[i].name); strcat(all, ": "); strcat(all, a->said[i].value); strcat(all, "\n"); }
    if (strcmp(a->url, url) || strcmp(all, want)) { printf("%s\n%s", a->url, all); abort(); }
    free(a);
}
static void most_addresses_are_just_that(void) { is("http://h/1.ts?a=b", "http://h/1.ts?a=b", ""); is("", "", ""); is("http://h/1|User-Agent=x", "http://h/1", "User-Agent: x\n"); }
static void what_the_server_wants_to_be_told_is_taken_apart(void) { is("http://h/1.ts|User-Agent=My%20App/1.0+x&Referer=http://r/?a%3Db%26c", "http://h/1.ts", "User-Agent: My App/1.0+x\nReferer: http://r/?a=b&c\n"); }
/// A line end would begin a header of its own, and a phone of any version may have sent it.
static void nothing_that_is_no_header_goes_out(void) {
    is("http://h/1|User-Agent=a%0D%0AHost: x&Referer=ş&Bad Name=x&=y&Cookie=%zz&Origin=o", "http://h/1", "Origin: o\n");
    is("http://h/1|Cookie=&Cookie=%&Cookie=%4&Cookie=%-1&Cookie=a%00b&Cookie=a%7F&Cookie=%C5%9F&Na_me=x&N\xC3\xA4me=x&Cookie&&", "http://h/1", "");
}
static void a_bar_without_a_header_belongs_to_the_address(void) { is("http://h/a|b", "http://h/a|b", ""); is("http://h/a?b=c|d", "http://h/a?b=c|d", ""); is("http://h/a|b|Origin=o", "http://h/a", ""); }
static void a_value_may_hold_anything_printable(void) { is("http://h/1|Cookie=a%3d1%3B b=%2c%25,|\"\\&Authorization=Basic eDp5==", "http://h/1", "Cookie: a=1; b=,%,|\"\\\nAuthorization: Basic eDp5==\n"); }
static void none_goes_out_twice(void) {
    is("http://h/1|Origin=a&Referer=r&origin=b", "http://h/1", "origin: b\nReferer: r\n");
    char many[2048] = "http://h/1|", *p = many + 11; for (int i = 0; i < 40; i++) p += snprintf(p, 60, "X%.*s=1&", i, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"); // more than there is room for
    struct address *a = address_of(many); assert(a && a->n == ADDRESS_MOST && !strcmp(address_says(a, "xAA"), "1") && !address_says(a, "Origin")); free(a);
}

int main(void) {
    most_addresses_are_just_that(); what_the_server_wants_to_be_told_is_taken_apart(); nothing_that_is_no_header_goes_out(); a_bar_without_a_header_belongs_to_the_address(); a_value_may_hold_anything_printable(); none_goes_out_twice();
    puts("address: 6 ok");
}
