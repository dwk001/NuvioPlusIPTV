#ifndef NUVIO_SPORTS_CORE_H
#define NUVIO_SPORTS_CORE_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#if defined(_WIN32) && defined(NUVIO_SPORTS_CORE_SHARED)
#  ifdef NUVIO_SPORTS_CORE_EXPORTS
#    define NUVIO_API __declspec(dllexport)
#  else
#    define NUVIO_API __declspec(dllimport)
#  endif
#elif defined(__GNUC__) || defined(__clang__)
#  define NUVIO_API __attribute__((visibility("default")))
#else
#  define NUVIO_API
#endif

#define NUVIO_SPORTS_CORE_VERSION 1u
#define NUVIO_SPORTS_MAGIC 0x4353564Eu /* "NVSC" little-endian */

/* Status codes */
enum {
    NUVIO_OK = 0,
    NUVIO_ERR_INVALID_ARG = -1,
    NUVIO_ERR_OOM = -2,
    NUVIO_ERR_LIMIT = -3,
    NUVIO_ERR_IO = -4,
    NUVIO_ERR_FORMAT = -5,
    NUVIO_ERR_STATE = -6
};

typedef struct NuvioEpg NuvioEpg;
typedef struct NuvioMatcher NuvioMatcher;

typedef struct {
    uint32_t key_off;
    uint32_t key_len;
    uint32_t name_off;
    uint32_t name_len;
} NuvioChannel;

typedef struct {
    int64_t start_ms;
    int64_t stop_ms;
    uint32_t channel_idx;
    uint32_t flags;       /* bit 0: has normalized ASCII title/desc */
    uint32_t title_off;
    uint32_t title_len;
    uint32_t desc_off;
    uint32_t desc_len;
} NuvioProgram;

#define NUVIO_PROG_FLAG_ASCII_NORM 1u

typedef struct {
    uint32_t channel_count;
    uint32_t program_count;
    size_t string_bytes;
    int finalized;
} NuvioEpgStats;

/* EPG arena lifecycle */
NUVIO_API NuvioEpg *nuvio_epg_create(uint32_t channel_hint, uint32_t program_hint, size_t string_bytes_hint);
NUVIO_API void nuvio_epg_destroy(NuvioEpg *epg);

/* Ingestion (before finalize). Returns channel index >= 0 or negative NUVIO_ERR_*. */
NUVIO_API int32_t nuvio_epg_add_channel(
    NuvioEpg *epg,
    const char *key, uint32_t key_len,
    const char *name, uint32_t name_len);

/* Appends a program; title/desc are stored normalized as lowercase ASCII with leading/trailing space. */
NUVIO_API int nuvio_epg_add_program(
    NuvioEpg *epg,
    uint32_t channel_idx,
    int64_t start_ms,
    int64_t stop_ms,
    const char *title, uint32_t title_len,
    const char *desc, uint32_t desc_len);

/* Sorts programs by start_ms and builds prefix max_stop_ms array for O(log N + K) overlap queries. */
NUVIO_API int nuvio_epg_finalize(NuvioEpg *epg);

NUVIO_API int nuvio_epg_stats(const NuvioEpg *epg, NuvioEpgStats *out);
NUVIO_API const NuvioChannel *nuvio_epg_channel(const NuvioEpg *epg, uint32_t idx);
NUVIO_API const NuvioProgram *nuvio_epg_program(const NuvioEpg *epg, uint32_t idx);
NUVIO_API const char *nuvio_epg_string(const NuvioEpg *epg, uint32_t off);

/* Zero-allocation time-window overlap query: [start_ms, stop_ms) overlaps [from_ms, to_ms).
 * Returns total matches found (even if > out_cap); writes up to out_cap indices. */
NUVIO_API int32_t nuvio_epg_query_window(
    const NuvioEpg *epg,
    int64_t from_ms,
    int64_t to_ms,
    uint32_t *out_indices,
    uint32_t out_cap);

/* Binary snapshot persistence for instant cold start. */
NUVIO_API int nuvio_epg_save(const NuvioEpg *epg, const char *path);
NUVIO_API NuvioEpg *nuvio_epg_load(const char *path, int *out_err);

/* Immutable Aho-Corasick matcher over normalized lowercase ASCII words/phrases. */
NUVIO_API NuvioMatcher *nuvio_matcher_create(const char *const *terms, uint32_t term_count, int *out_err);
NUVIO_API void nuvio_matcher_destroy(NuvioMatcher *matcher);

/* Returns 1 if any whole-word/phrase term matches normalized ASCII text, 0 otherwise. */
NUVIO_API int nuvio_matcher_matches_norm(const NuvioMatcher *matcher, const uint8_t *norm, uint32_t len);

/* Combined zero-allocation window + word-boundary scan directly over the flat EPG arena.
 * Returns total matching programs (even if > out_cap); writes up to out_cap indices. */
NUVIO_API int32_t nuvio_epg_scan_window(
    const NuvioEpg *epg,
    const NuvioMatcher *matcher,
    int64_t from_ms,
    int64_t to_ms,
    uint32_t *out_indices,
    uint32_t out_cap);

#ifdef __cplusplus
}
#endif

#endif /* NUVIO_SPORTS_CORE_H */
