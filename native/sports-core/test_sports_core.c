#include "nuvio_sports_core.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#define CHECK(expr) do { \
    if (!(expr)) { \
        fprintf(stderr, "CHECK FAILED at %s:%d: %s\n", __FILE__, __LINE__, #expr); \
        exit(1); \
    } \
} while (0)

static double now_ms(void) {
    struct timespec ts;
    timespec_get(&ts, TIME_UTC);
    return (double)ts.tv_sec * 1000.0 + (double)ts.tv_nsec / 1.0e6;
}

static void test_basic_and_word_boundaries(void) {
    NuvioEpg *epg = nuvio_epg_create(8, 16, 1024);
    CHECK(epg != NULL);

    int32_t ch0 = nuvio_epg_add_channel(epg, "espn1", 5, "ESPN HD", 7);
    int32_t ch1 = nuvio_epg_add_channel(epg, "fox1", 4, "FOX HD", 6);
    CHECK(ch0 == 0 && ch1 == 1);

    /* Intentionally unsorted inserts */
    CHECK(nuvio_epg_add_program(epg, 1, 2000, 3000, "Late News", 9, "Weather & traffic", 17) == NUVIO_OK);
    CHECK(nuvio_epg_add_program(epg, 0, 1000, 2500, "NFL: Bears @ Lions!", 19, "Live football", 13) == NUVIO_OK);
    CHECK(nuvio_epg_add_program(epg, 0, 1200, 1800, "Catalogs & Bearskin", 19, "Not a sports word match", 23) == NUVIO_OK);
    CHECK(nuvio_epg_add_program(epg, 1, 1500, 2200, "Classic Movie", 13, "Featuring Red and Blue teams", 28) == NUVIO_OK);
    CHECK(nuvio_epg_add_program(epg, 1, 1600, 2400, "A&B Cup Final", 13, "Championship", 12) == NUVIO_OK);

    CHECK(nuvio_epg_finalize(epg) == NUVIO_OK);

    /* Verify binary window query overlap [1100, 1550) -> 1000..2500, 1200..1800, 1500..2200 */
    uint32_t out[16];
    int32_t n = nuvio_epg_query_window(epg, 1100, 1550, out, 16);
    CHECK(n == 3);

    /* Verify Aho-Corasick word boundary matching */
    const char *terms[] = { "bears", "lions", "a and b" };
    int err = 0;
    NuvioMatcher *m = nuvio_matcher_create(terms, 3, &err);
    CHECK(m != NULL && err == NUVIO_OK);

    int32_t hits = nuvio_epg_scan_window(epg, m, 0, 4000, out, 16);
    /* Should match "NFL: Bears @ Lions!" and "A&B Cup Final", NOT "Bearskin". */
    CHECK(hits == 2);
    CHECK(strstr(nuvio_epg_string(epg, nuvio_epg_program(epg, out[0])->title_off), "bears") != NULL);
    CHECK(strstr(nuvio_epg_string(epg, nuvio_epg_program(epg, out[1])->title_off), "a and b") != NULL);

    /* Reject duplicate term */
    const char *dup[] = { "bears", "bears" };
    CHECK(nuvio_matcher_create(dup, 2, &err) == NULL && err == NUVIO_ERR_INVALID_ARG);

    /* Snapshot save / load round-trip */
    const char *snap = "test_sports_core_snap.bin";
    CHECK(nuvio_epg_save(epg, snap) == NUVIO_OK);

    NuvioEpg *loaded = nuvio_epg_load(snap, &err);
    CHECK(loaded != NULL && err == NUVIO_OK);
    NuvioEpgStats st;
    memset(&st, 0, sizeof(st));
    CHECK(nuvio_epg_stats(loaded, &st) == NUVIO_OK);
    CHECK(st.channel_count == 2 && st.program_count == 5 && st.finalized == 1);

    int32_t loaded_hits = nuvio_epg_scan_window(loaded, m, 0, 4000, out, 16);
    CHECK(loaded_hits == 2);

    /* Corrupt snapshot must be rejected */
    FILE *fp = fopen(snap, "wb");
    CHECK(fp != NULL);
    CHECK(fwrite("BAD!", 1, 4, fp) == 4);
    CHECK(fclose(fp) == 0);
    CHECK(nuvio_epg_load(snap, &err) == NULL && err == NUVIO_ERR_FORMAT);
    remove(snap);

    nuvio_matcher_destroy(m);
    nuvio_epg_destroy(loaded);
    nuvio_epg_destroy(epg);
    printf("unit tests: PASS\n");
}

static void bench_50k_programs(void) {
    const uint32_t channels = 500;
    const uint32_t programs = 50000;
    double t0 = now_ms();
    NuvioEpg *epg = nuvio_epg_create(channels, programs, (size_t)programs * 64u);
    CHECK(epg != NULL);
    for (uint32_t c = 0; c < channels; c++) {
        char key[32], name[64];
        int kl = snprintf(key, sizeof(key), "ch_%u", c);
        int nl = snprintf(name, sizeof(name), "Channel %u HD", c);
        CHECK(kl > 0 && nl > 0);
        CHECK(nuvio_epg_add_channel(epg, key, (uint32_t)kl, name, (uint32_t)nl) == (int32_t)c);
    }
    for (uint32_t i = 0; i < programs; i++) {
        int64_t start = (int64_t)(i % 1000u) * 1800000LL;
        int64_t stop = start + 3600000LL;
        const char *title = (i % 97u == 0) ? "NFL Live: Kansas City Chiefs vs Buffalo Bills"
                          : (i % 53u == 0) ? "Premier League: Arsenal vs Chelsea"
                          : "Evening Documentary and Local News Broadcast";
        const char *desc = "Scheduled programming across regional network affiliates";
        CHECK(nuvio_epg_add_program(epg, i % channels, start, stop,
            title, (uint32_t)strlen(title), desc, (uint32_t)strlen(desc)) == NUVIO_OK);
    }
    CHECK(nuvio_epg_finalize(epg) == NUVIO_OK);
    double t_build = now_ms() - t0;

    const char *terms[] = {
        "chiefs", "bills", "lakers", "celtics", "arsenal", "chelsea",
        "liverpool", "yankees", "dodgers", "packers", "bears", "lions",
        "cowboys", "eagles", "ravens", "bengals", "steelers", "broncos",
        "manchester united", "real madrid", "barcelona", "formula 1",
        "grand prix", "ufc", "nba", "nfl", "nhl", "mlb"
    };
    int err = 0;
    NuvioMatcher *m = nuvio_matcher_create(terms, (uint32_t)(sizeof(terms) / sizeof(terms[0])), &err);
    CHECK(m != NULL && err == NUVIO_OK);

    uint32_t out[4096];
    int64_t from_ms = 200LL * 1800000LL;
    int64_t to_ms = 204LL * 1800000LL;
    double t1 = now_ms();
    int32_t total = 0;
    for (int iter = 0; iter < 100; iter++) {
        total = nuvio_epg_scan_window(epg, m, from_ms, to_ms, out, 4096);
    }
    double t_scan = (now_ms() - t1) / 100.0;

    const char *snap = "bench_sports_core_snap.bin";
    CHECK(nuvio_epg_save(epg, snap) == NUVIO_OK);
    double t2 = now_ms();
    NuvioEpg *loaded = nuvio_epg_load(snap, &err);
    double t_load = now_ms() - t2;
    CHECK(loaded != NULL && err == NUVIO_OK);
    remove(snap);

    NuvioEpgStats st;
    memset(&st, 0, sizeof(st));
    CHECK(nuvio_epg_stats(epg, &st) == NUVIO_OK);
    printf("bench (50k programs, %.2f MiB arena): build=%.2f ms, snapshot_load=%.2f ms, scan_window=%.3f ms (matches=%d)\n",
        (double)st.string_bytes / (1024.0 * 1024.0), t_build, t_load, t_scan, total);

    nuvio_matcher_destroy(m);
    nuvio_epg_destroy(loaded);
    nuvio_epg_destroy(epg);
}

int main(void) {
    test_basic_and_word_boundaries();
    bench_50k_programs();
    return 0;
}
