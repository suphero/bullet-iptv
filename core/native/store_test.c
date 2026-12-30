#include "list_store.h"

#include <fcntl.h>
#include <pthread.h>
#include <signal.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/resource.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>
#include <zlib.h>

static int failed;
#define CHECK(x) do { if (!(x)) { failed++; printf("FAIL %s:%d %s\n", __func__, __LINE__, #x); } } while (0)

static char dir[256], file[300];

static void fresh(void) {
    list_close();
    snprintf(dir, sizeof dir, "%s/list-test-XXXXXX", getenv("TMPDIR") ? getenv("TMPDIR") : "/tmp");
    if (!mkdtemp(dir)) abort();
    snprintf(file, sizeof file, "%s/new", dir);
}

/* `n` films; every address ends in the tag, so that two lists of one size differ. */
static void make(const char *path, int n, const char *tag) {
    FILE *f = fopen(path, "w");
    fputs("#EXTM3U\n", f);
    for (int i = 0; i < n; i++) fprintf(f, "#EXTINF:-1 group-title=\"TR\",Film %d\nhttp://h/movie/%s/%d.mkv\n", i, tag, i);
    fclose(f);
}

static enum list_verdict offer(int n, const char *tag) {
    make(file, n, tag);
    struct list_offer o;
    CHECK(list_offer(dir, file, &o) == LIST_OK);
    CHECK(o.verdict != LIST_TAKE || o.now == (uint64_t)n);
    return o.verdict;
}

/* True when the list in use is whole and is the one with this tag. */
static bool holds(const char *tag) {
    size_t len;
    uint64_t source;
    const uint8_t *index = list_index(list_version(), &len, &source);
    char want[64], got[64];
    int n = snprintf(want, sizeof want, "http://h/movie/%s/0.mkv", tag);
    const char *head = "#EXTM3U\n#EXTINF:-1 group-title=\"TR\",Film 0\n";
    return index && len > 32 && list_url(list_version(), (uint32_t)strlen(head), (uint32_t)n, got, sizeof got) && strcmp(got, want) == 0;
}

static int files_named(const char *start) {
    char cmd[400];
    snprintf(cmd, sizeof cmd, "ls '%s' | grep -c '^%s'", dir, start);
    FILE *p = popen(cmd, "r");
    int n = -1;
    if (fscanf(p, "%d", &n) != 1) n = -1;
    pclose(p);
    return n;
}

static void first_list_and_again(void) {
    fresh();
    CHECK(list_open(dir) == LIST_NONE);
    CHECK(list_version() == 0);
    CHECK(offer(100, "a") == LIST_TAKE);
    CHECK(list_version() == 0);
    CHECK(list_accept(dir) == LIST_OK);
    CHECK(holds("a"));
    CHECK(list_open(dir) == LIST_OK);
    CHECK(holds("a"));
    CHECK(offer(100, "a") == LIST_SAME);
    CHECK(offer(100, "b") == LIST_TAKE); /* only the addresses changed */
    CHECK(list_accept(dir) == LIST_OK);
    CHECK(holds("b"));
    CHECK(files_named("list-") == 2);
}

static void refused_list_leaves_old(void) {
    fresh();
    offer(100, "a");
    list_accept(dir);
    CHECK(offer(0, "x") == LIST_EMPTY);
    CHECK(offer(49, "x") == LIST_ASK);
    CHECK(holds("a"));
    list_discard(dir);
    CHECK(list_accept(dir) == LIST_NONE);
    FILE *f = fopen(file, "w");
    fputs("<html>403</html>\n", f);
    fclose(f);
    struct list_offer o;
    CHECK(list_offer(dir, file, &o) == LIST_OK && o.verdict == LIST_NOT_A_LIST);
    make(file, 100, "x");
    truncate(file, 2000);
    CHECK(list_offer(dir, file, &o) == LIST_OK && o.verdict == LIST_CUT);
    CHECK(list_offer(dir, "/nowhere/at/all", &o) == LIST_IO);
    CHECK(holds("a"));
    CHECK(list_open(dir) == LIST_OK && holds("a"));
    CHECK(files_named("list-") == 2);
    CHECK(offer(49, "y") == LIST_ASK); /* the user says yes */
    CHECK(list_accept(dir) == LIST_OK && holds("y"));
}

static void stale_index_is_rebuilt(void) {
    fresh();
    offer(100, "a");
    list_accept(dir);
    char idx[300];
    snprintf(idx, sizeof idx, "%s/list-1.idx", dir);
    int fd = open(idx, O_WRONLY);
    CHECK(pwrite(fd, "zz", 2, 500) == 2);
    close(fd);
    CHECK(list_open(dir) == LIST_OK && holds("a"));
    unlink(idx);
    CHECK(list_open(dir) == LIST_OK && holds("a"));
    truncate(idx, 0);
    CHECK(list_open(dir) == LIST_OK && holds("a"));
}

static void over_100_mb_is_refused(void) {
    fresh();
    offer(100, "a");
    list_accept(dir);
    make(file, 10, "x");
    truncate(file, LIST_MAX_BYTES + 1L);
    struct list_offer o;
    CHECK(list_offer(dir, file, &o) == LIST_OK && o.verdict == LIST_TOO_BIG);
    CHECK(holds("a"));
    CHECK(files_named("list-") == 2);
}

static void disk_full(void) {
    fresh();
    offer(100, "a");
    list_accept(dir);
    make(file, 20000, "x");
    signal(SIGXFSZ, SIG_IGN);
    struct rlimit old, small;
    getrlimit(RLIMIT_FSIZE, &old);
    struct stat info;
    stat(file, &info);
    /* First the list itself does not fit, then only its index */
    for (int i = 0; i < 2; i++) {
        small = old;
        small.rlim_cur = i ? (rlim_t)info.st_size : 500000;
        setrlimit(RLIMIT_FSIZE, &small);
        struct list_offer o;
        CHECK(list_offer(dir, file, &o) == LIST_IO);
        setrlimit(RLIMIT_FSIZE, &old);
        CHECK(holds("a"));
        CHECK(files_named("list-") == 2);
    }
    /* The list does not fit, but the index of its written part would */
    make(file, 100, "x");
    FILE *f = fopen(file, "a");
    for (int i = 0; i < 20000; i++) fprintf(f, "# %060d\n", i);
    fclose(f);
    small = old;
    small.rlim_cur = 500000;
    setrlimit(RLIMIT_FSIZE, &small);
    struct list_offer o;
    CHECK(list_offer(dir, file, &o) == LIST_IO);
    setrlimit(RLIMIT_FSIZE, &old);
    CHECK(files_named("list-") == 2);
    CHECK(list_open(dir) == LIST_OK && holds("a"));
}

/* The process dies at a random moment of a change; the next start finds the old or the new list, whole. */
static void killed_while_importing(int rounds) {
    fresh();
    offer(20000, "a");
    list_accept(dir);
    list_close();
    char tag[2] = "a", next[2] = "b";
    int olds = 0, news = 0;
    for (int i = 0; i < rounds; i++) {
        make(file, 20000, next);
        pid_t pid = fork();
        if (pid == 0) {
            struct list_offer o;
            if (list_open(dir) == LIST_OK && list_offer(dir, file, &o) == LIST_OK) list_accept(dir);
            _exit(0);
        }
        struct timespec t = {0, (i * 2654435761u % 60000) * 1000L};
        nanosleep(&t, NULL);
        kill(pid, SIGKILL);
        waitpid(pid, NULL, 0);
        CHECK(list_open(dir) == LIST_OK);
        CHECK(files_named("list-") == 2);
        if (holds(next)) { news++; tag[0] = next[0]; next[0] = tag[0] == 'z' ? 'b' : (char)(tag[0] + 1); }
        else { olds++; CHECK(holds(tag)); }
        list_close();
    }
    printf("killed %d times: %d old, %d new\n", rounds, olds, news);
    CHECK(olds > 0 && news > 0);
}

static atomic_bool stop;
static atomic_long reads;
static void *read_on(void *arg) {
    (void)arg;
    char url[128];
    while (!stop) {
        uint32_t v = list_version();
        size_t len;
        uint64_t source;
        /* Two changes may pass between the calls; then the answer is no, never another list's address. */
        if (list_url(v, 43, 22, url, sizeof url) && strncmp(url, "http://h/movie/", 15) != 0) abort();
        list_index(v, &len, &source);
        reads++;
    }
    return NULL;
}

static void reader_during_swap(void) {
    fresh();
    offer(500, "a");
    list_accept(dir);
    pthread_t t[3];
    for (int i = 0; i < 3; i++) pthread_create(&t[i], NULL, read_on, NULL);
    for (int i = 0; i < 40; i++) {
        char tag[2] = {(char)('b' + i % 20), 0};
        CHECK(offer(500, tag) == LIST_TAKE);
        CHECK(list_accept(dir) == LIST_OK && holds(tag));
    }
    stop = true;
    for (int i = 0; i < 3; i++) pthread_join(t[i], NULL);
    CHECK(reads > 100);
}

/* An app started before the phone was unlocked, or out of file handles, must not lose the list. */
static void unreadable_current_keeps_the_list(void) {
    fresh();
    offer(100, "a");
    list_accept(dir);
    char cur[300];
    snprintf(cur, sizeof cur, "%s/current", dir);
    chmod(cur, 0);
    CHECK(list_open(dir) == LIST_IO);
    CHECK(files_named("list-") == 2);
    chmod(cur, 0600);
    CHECK(list_open(dir) == LIST_OK && holds("a"));
    make(cur, 0, "x"); /* nonsense inside */
    CHECK(list_open(dir) == LIST_IO);
    CHECK(files_named("list-") == 2);
}

/* The list in use cannot be opened now; a new one must neither overwrite it nor take over its index. */
static void offer_after_a_failed_open(void) {
    fresh();
    offer(100, "a");
    list_accept(dir);
    char idx[300];
    snprintf(idx, sizeof idx, "%s/list-1.idx", dir);
    truncate(idx, 10);
    chmod(dir, 0500);
    CHECK(list_open(dir) == LIST_IO);
    chmod(dir, 0700);
    make(file, 100, "x");
    truncate(file, 2000);
    struct list_offer o;
    CHECK(list_offer(dir, file, &o) == LIST_OK && o.verdict == LIST_CUT);
    CHECK(list_open(dir) == LIST_OK && holds("a"));

    offer(100, "b");
    list_accept(dir);
    char cur[300];
    snprintf(cur, sizeof cur, "%s/current", dir);
    chmod(cur, 0);
    CHECK(list_open(dir) == LIST_IO);
    CHECK(offer(3, "c") == LIST_ASK); /* there is a list, only its size is not known */
    list_discard(dir);
    CHECK(offer(100, "d") == LIST_ASK);
    CHECK(list_accept(dir) == LIST_OK && holds("d"));
    CHECK(offer(100, "e") == LIST_TAKE);
    CHECK(list_accept(dir) == LIST_OK && holds("e"));
    CHECK(list_open(dir) == LIST_OK && holds("e"));
}

static void the_list_before_is_still_answered(void) {
    fresh();
    offer(100, "a");
    list_accept(dir);
    size_t len, len2;
    uint64_t source;
    uint32_t old = list_version();
    const uint8_t *index = list_index(old, &len, &source);
    uint64_t sum = 0, again = 0;
    for (size_t i = 0; i < len; i++) sum = sum * 31 + index[i];
    offer(300, "b");
    list_accept(dir);
    for (size_t i = 0; i < len; i++) again = again * 31 + index[i];
    CHECK(sum == again);
    CHECK(list_index(old, &len2, &source) == index && len2 == len);
    char url[64];
    CHECK(list_url(old, 43, 22, url, sizeof url) && strcmp(url, "http://h/movie/a/0.mkv") == 0);
    CHECK(list_url(list_version(), 43, 22, url, sizeof url) && strcmp(url, "http://h/movie/b/0.mkv") == 0);
    offer(300, "c");
    list_accept(dir);
    CHECK(!list_url(old, 43, 22, url, sizeof url));
}

static void bad_places(void) {
    fresh();
    char url[64];
    CHECK(!list_url(0, 0, 5, url, sizeof url));
    offer(100, "a");
    list_accept(dir);
    CHECK(!list_url(1, 0xFFFFFFF0u, 40, url, sizeof url));
    CHECK(!list_url(1, 0, 64, url, sizeof url));
    CHECK(!list_url(1, 0, 0, url, sizeof url));
    CHECK(!list_url(7, 0, 5, url, sizeof url));
}

/* Only the address of an account leads somewhere, and what does not fit is not written. */
static void when_an_account_ends(void) {
    const char *a = "http://h/get.php?username=a&password=b&type=m3u_plus", *to = "http://h/player_api.php?username=a&password=b", *other = "http://h/list.m3u";
    uint8_t out[64];
    CHECK(list_ends_url((const uint8_t *)a, strlen(a), out, sizeof out) == strlen(to) && memcmp(out, to, strlen(to)) == 0);
    CHECK(list_ends_url((const uint8_t *)a, strlen(a), out, 10) == 0 && list_ends_url((const uint8_t *)other, strlen(other), out, sizeof out) == 0);
    const char *yes = "{\"user_info\":{\"auth\":1,\"exp_date\":\"1830000000\"}}", *no = "{\"user_info\":{\"auth\":0}}", *odd = "<html>";
    CHECK(list_ends_in((const uint8_t *)yes, strlen(yes)) == 1830000000 && list_ends_in((const uint8_t *)no, strlen(no)) == LIST_ENDS_REFUSED);
    CHECK(list_ends_in((const uint8_t *)odd, strlen(odd)) == LIST_ENDS_ODD && list_ends_in(NULL, 0) == LIST_ENDS_ODD);
}

/* A list that came over a network: its end may be missing without a trace. */
static void a_list_from_afar(void) {
    struct list_offer o;
    CHECK(offer(100, "aa") == LIST_TAKE && list_accept(dir) == LIST_OK);
    make(file, 97, "bb");
    struct stat st;
    stat(file, &st);
    CHECK(list_arrived(dir, file, st.st_size + 1, &o) == LIST_OK && o.verdict == LIST_CUT && holds("aa"));
    CHECK(list_accept(dir) == LIST_NONE);
    CHECK(list_arrived(dir, file, st.st_size, &o) == LIST_OK && o.verdict == LIST_TAKE);
    CHECK(list_arrived(dir, file, -1, &o) == LIST_OK && o.verdict == LIST_TAKE);
    make(file, 94, "cc");
    CHECK(list_arrived(dir, file, -1, &o) == LIST_OK && o.verdict == LIST_ASK && o.before == 100 && o.now == 94);
    CHECK(list_accept(dir) == LIST_OK && holds("cc"));
    size_t n = 0;
    const uint8_t *b = list_bytes(list_version(), &n);
    CHECK(b && n > 7 && memcmp(b, "#EXTM3U", 7) == 0);
    stat(file, &st);
    CHECK(n == (size_t)st.st_size && !list_bytes(list_version() + 9, &n));
}

/* The bytes of `file` packed, and only the first `keep` of them when that is not 0. */
static void pack(const char *file, const char *to, size_t keep) {
    static char d[1 << 20]; FILE *f = fopen(file, "rb"); size_t n = fread(d, 1, sizeof d, f); fclose(f);
    gzFile g = gzopen(to, "wb"); gzwrite(g, d, (unsigned)n); gzclose(g);
    if (keep) CHECK(truncate(to, (off_t)keep) == 0);
}
static void packed_list(void) {
    fresh();
    char gz[1100]; snprintf(gz, sizeof gz, "%s.gz", file);
    struct list_offer o; struct stat st;
    make(file, 100, "aa"); pack(file, gz, 0); stat(gz, &st);
    CHECK(list_open(dir) == LIST_NONE);
    CHECK(list_arrived(dir, gz, st.st_size, &o) == LIST_OK && o.verdict == LIST_TAKE && o.now == 100);
    CHECK(list_accept(dir) == LIST_OK && holds("aa"));
    make(file, 100, "bb"); pack(file, gz, (size_t)st.st_size / 2);
    CHECK(list_arrived(dir, gz, -1, &o) == LIST_OK && o.verdict == LIST_CUT && o.before == 100 && holds("aa"));
    CHECK(list_accept(dir) == LIST_NONE);
    unlink(gz); list_close();
}

static void write_text(const char *path, const char *text) { FILE *f = fopen(path, "w"); fputs(text, f); fclose(f); }
/* Whether the list in use has this text at its very end. */
static bool ends_with(const char *text) {
    size_t n; const uint8_t *b = list_bytes(list_version(), &n);
    return b && n >= strlen(text) && memcmp(b + n - strlen(text), text, strlen(text)) == 0;
}

static void covers_go_behind_the_list(void) {
    fresh();
    char answer[300]; snprintf(answer, sizeof answer, "%s/answer", dir);
    struct list_offer o; struct stat st;
    const char *one = "#X-SERIES-COVER:http://p/1.jpg Dizi\n", *two = "#X-SERIES-COVER:http://p/2.jpg Dizi\n";
    CHECK(list_open(dir) == LIST_NONE);
    make(file, 100, "aa"); stat(file, &st);
    write_text(answer, "[{\"name\":\"Dizi\",\"cover\":\"http:\\/\\/p\\/1.jpg\"}]");
    CHECK(list_arrived_with(dir, file, st.st_size, answer, &o) == LIST_OK && o.verdict == LIST_TAKE && o.now == 100);
    CHECK(list_accept(dir) == LIST_OK && holds("aa") && ends_with(one));
    CHECK(list_arrived_with(dir, file, st.st_size, answer, &o) == LIST_OK && o.verdict == LIST_SAME);
    /* No answer, or a bad one: the last covers stay, and the list is still the same one. */
    CHECK(list_arrived_with(dir, file, -1, "/nowhere", &o) == LIST_OK && o.verdict == LIST_SAME);
    write_text(answer, "<html>");
    CHECK(list_arrived_with(dir, file, -1, answer, &o) == LIST_OK && o.verdict == LIST_SAME);
    write_text(answer, "[{\"name\":\"Dizi\",\"cover\":\"http://p/2.jpg\"}]");
    CHECK(list_arrived_with(dir, file, -1, answer, &o) == LIST_OK && o.verdict == LIST_TAKE);
    CHECK(list_accept(dir) == LIST_OK && ends_with(two));
    CHECK(list_open(dir) == LIST_OK && ends_with(two));
    /* One that a person or the box gave stays as it is. */
    make(file, 100, "bb");
    CHECK(list_arrived(dir, file, -1, &o) == LIST_OK && o.verdict == LIST_TAKE);
    CHECK(list_accept(dir) == LIST_OK && holds("bb") && !ends_with(two));
    /* What stops inside a line or an entry stays suspicious. */
    make(file, 100, "cc"); FILE *f = fopen(file, "a"); fputs("#EXTINF:-1,Film", f); fclose(f);
    CHECK(list_arrived_with(dir, file, -1, answer, &o) == LIST_OK && o.verdict == LIST_CUT);
    f = fopen(file, "a"); fputs("\n", f); fclose(f);
    CHECK(list_arrived_with(dir, file, -1, answer, &o) == LIST_OK && o.verdict == LIST_CUT && holds("bb"));
    CHECK(files_named("covers") == 1);
    uint8_t to[200]; const char *a = "http://h/get.php?username=u&password=p", *q = "http://h/player_api.php?username=u&password=p&action=get_series";
    CHECK(list_covers_url((const uint8_t *)a, strlen(a), to, sizeof to) == strlen(q) && memcmp(to, q, strlen(q)) == 0);
    CHECK(list_covers_url((const uint8_t *)a, strlen(a), to, 10) == 0 && list_covers_url((const uint8_t *)"http://h/a.m3u", 14, to, sizeof to) == 0);
    unlink(answer); list_close();
}

/* Several lists, each in a folder of its own: changing between them keeps the files, and no number means two lists. */
static void another_folder(void) {
    fresh();
    char first[256], second[256];
    strcpy(first, dir);
    offer(100, "a");
    CHECK(list_accept(dir) == LIST_OK);
    const uint32_t a = list_version();
    fresh();
    strcpy(second, dir);
    strcpy(dir, first);
    CHECK(list_open(dir) == LIST_OK && holds("a"));
    CHECK(list_use(second) == LIST_NONE && holds("a")); /* nothing there: the one in use stays */
    strcpy(dir, second);
    snprintf(file, sizeof file, "%s/new", dir);
    CHECK(offer(10, "b") == LIST_TAKE); /* judged by its own last file only, and it has none */
    CHECK(holds("a"));
    CHECK(list_accept(first) == LIST_NONE); /* it waits for the other folder */
    CHECK(list_accept(dir) == LIST_OK && holds("b"));
    const uint32_t b = list_version();
    CHECK(b > a);
    char url[64];
    CHECK(list_url(a, 41, 22, url, sizeof url) && strstr(url, "/a/")); /* the screen may still show the one before */
    CHECK(list_use(first) == LIST_OK && holds("a"));
    CHECK(list_version() > b);
    CHECK(list_url(b, 41, 22, url, sizeof url) && strstr(url, "/b/"));
    CHECK(files_named("list-") == 2); /* of the second */
    CHECK(list_use(second) == LIST_OK && holds("b"));
    CHECK(list_use(second) == LIST_OK && holds("b"));
    CHECK(files_named("list-") == 2);
    CHECK(offer(4, "c") == LIST_ASK); /* now its own last file counts */
    CHECK(list_use(first) == LIST_OK && holds("a")); /* what waited for an answer is gone */
    CHECK(list_accept(second) == LIST_NONE);
    strcpy(dir, first);
    CHECK(files_named("list-") == 2);
    CHECK(list_open(second) == LIST_OK && holds("b"));
    CHECK(list_open(first) == LIST_OK && holds("a"));
}

int main(int argc, char **argv) {
    if (argc > 1 && strcmp(argv[1], "threads") == 0) reader_during_swap();
    else {
        first_list_and_again();
        packed_list();
        refused_list_leaves_old();
        stale_index_is_rebuilt();
        over_100_mb_is_refused();
        disk_full();
        unreadable_current_keeps_the_list();
        offer_after_a_failed_open();
        the_list_before_is_still_answered();
        bad_places();
        another_folder();
        a_list_from_afar();
        when_an_account_ends();
        reader_during_swap();
        killed_while_importing(argc > 1 ? atoi(argv[1]) : 60);
        covers_go_behind_the_list();
    }
    list_close();
    printf("failed %d\n", failed);
    return failed != 0;
}
