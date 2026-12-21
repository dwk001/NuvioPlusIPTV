#include "nuvio_sports_core.h"

#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define MAX_CHANNELS 250000u
#define MAX_PROGRAMS 2000000u
#define MAX_STRING_BYTES (256u * 1024u * 1024u)
#define MAX_TERMS 4096u
#define MAX_TERM_CHARS 262144u
#define ALPHABET 37
#define DENSE_EDGE_THRESHOLD 4
#define MAX_DENSE_NODES 2048

struct NuvioEpg {
    NuvioChannel *channels;
    uint32_t channel_count;
    uint32_t channel_cap;

    NuvioProgram *programs;
    uint32_t program_count;
    uint32_t program_cap;

    int64_t *max_stop_prefix;

    uint8_t *strings;
    size_t string_used;
    size_t string_cap;

    int finalized;
};

typedef struct {
    int32_t edge;
    int32_t fail;
    int32_t terminal;
    int32_t output;
    int32_t dense;
} AcNode;

typedef struct {
    int32_t symbol;
    int32_t target;
    int32_t next;
} AcEdge;

struct NuvioMatcher {
    int32_t nodes;
    int32_t edges;
    int32_t dense_count;
    AcNode *node;
    AcEdge *edge;
    int32_t *dense;
    int32_t *length;
};

typedef struct {
    uint32_t magic;
    uint32_t version;
    uint32_t channel_count;
    uint32_t program_count;
    uint64_t string_bytes;
    uint32_t channel_size;
    uint32_t program_size;
} SnapshotHeader;

static int ensure_channels(NuvioEpg *epg, uint32_t needed) {
    if (needed > MAX_CHANNELS) return NUVIO_ERR_LIMIT;
    if (needed <= epg->channel_cap) return NUVIO_OK;
    uint32_t cap = epg->channel_cap ? epg->channel_cap : 64u;
    while (cap < needed) {
        if (cap > MAX_CHANNELS / 2u) { cap = MAX_CHANNELS; break; }
        cap *= 2u;
    }
    NuvioChannel *next = (NuvioChannel *)realloc(epg->channels, (size_t)cap * sizeof(NuvioChannel));
    if (!next) return NUVIO_ERR_OOM;
    epg->channels = next;
    epg->channel_cap = cap;
    return NUVIO_OK;
}

static int ensure_programs(NuvioEpg *epg, uint32_t needed) {
    if (needed > MAX_PROGRAMS) return NUVIO_ERR_LIMIT;
    if (needed <= epg->program_cap) return NUVIO_OK;
    uint32_t cap = epg->program_cap ? epg->program_cap : 256u;
    while (cap < needed) {
        if (cap > MAX_PROGRAMS / 2u) { cap = MAX_PROGRAMS; break; }
        cap *= 2u;
    }
    NuvioProgram *next = (NuvioProgram *)realloc(epg->programs, (size_t)cap * sizeof(NuvioProgram));
    if (!next) return NUVIO_ERR_OOM;
    epg->programs = next;
    epg->program_cap = cap;
    return NUVIO_OK;
}

static int ensure_strings(NuvioEpg *epg, size_t extra) {
    if (extra > MAX_STRING_BYTES - epg->string_used) return NUVIO_ERR_LIMIT;
    size_t needed = epg->string_used + extra;
    if (needed <= epg->string_cap) return NUVIO_OK;
    size_t cap = epg->string_cap ? epg->string_cap : 4096u;
    while (cap < needed) {
        if (cap > MAX_STRING_BYTES / 2u) { cap = MAX_STRING_BYTES; break; }
        cap *= 2u;
    }
    uint8_t *next = (uint8_t *)realloc(epg->strings, cap);
    if (!next) return NUVIO_ERR_OOM;
    epg->strings = next;
    epg->string_cap = cap;
    return NUVIO_OK;
}

static int append_raw_string(NuvioEpg *epg, const char *src, uint32_t len, uint32_t *out_off) {
    int rc = ensure_strings(epg, (size_t)len + 1u);
    if (rc != NUVIO_OK) return rc;
    uint32_t off = (uint32_t)epg->string_used;
    if (len > 0) memcpy(epg->strings + off, src, len);
    epg->strings[off + len] = '\0';
    epg->string_used += (size_t)len + 1u;
    *out_off = off;
    return NUVIO_OK;
}

/* Exact ASCII normalization parity with SportsCatalog.asciiNorm, returning byte length. */
static int append_norm_ascii(NuvioEpg *epg, const char *src, uint32_t len, uint32_t *out_off, uint32_t *out_len) {
    size_t max_bytes = (size_t)len * 4u + 3u; /* +1 for trailing NUL */
    int rc = ensure_strings(epg, max_bytes);
    if (rc != NUVIO_OK) return rc;
    uint32_t off = (uint32_t)epg->string_used;
    uint8_t *out = epg->strings + off;
    uint32_t n = 1u;
    int space = 1;
    out[0] = ' ';
    for (uint32_t i = 0; i < len; i++) {
        uint8_t c = (uint8_t)src[i];
        if (c >= 'A' && c <= 'Z') c = (uint8_t)(c + 32);
        if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
            out[n++] = c;
            space = 0;
        } else if (c == '&') {
            if (!space) out[n++] = ' ';
            out[n++] = 'a';
            out[n++] = 'n';
            out[n++] = 'd';
            out[n++] = ' ';
            space = 1;
        } else if (!space) {
            out[n++] = ' ';
            space = 1;
        }
    }
    if (!space || n == 1u) out[n++] = ' ';
    out[n] = '\0';
    epg->string_used += (size_t)n + 1u;
    *out_off = off;
    *out_len = n;
    return NUVIO_OK;
}

NuvioEpg *nuvio_epg_create(uint32_t channel_hint, uint32_t program_hint, size_t string_bytes_hint) {
    NuvioEpg *epg = (NuvioEpg *)calloc(1, sizeof(NuvioEpg));
    if (!epg) return NULL;
    if (channel_hint > 0 && ensure_channels(epg, channel_hint) != NUVIO_OK) { nuvio_epg_destroy(epg); return NULL; }
    if (program_hint > 0 && ensure_programs(epg, program_hint) != NUVIO_OK) { nuvio_epg_destroy(epg); return NULL; }
    if (string_bytes_hint > 0 && ensure_strings(epg, string_bytes_hint) != NUVIO_OK) { nuvio_epg_destroy(epg); return NULL; }
    return epg;
}

void nuvio_epg_destroy(NuvioEpg *epg) {
    if (!epg) return;
    free(epg->channels);
    free(epg->programs);
    free(epg->max_stop_prefix);
    free(epg->strings);
    free(epg);
}

int32_t nuvio_epg_add_channel(
    NuvioEpg *epg,
    const char *key, uint32_t key_len,
    const char *name, uint32_t name_len) {
    if (!epg || epg->finalized || (!key && key_len > 0) || (!name && name_len > 0)) return NUVIO_ERR_INVALID_ARG;
    if (epg->channel_count >= MAX_CHANNELS) return NUVIO_ERR_LIMIT;
    int rc = ensure_channels(epg, epg->channel_count + 1u);
    if (rc != NUVIO_OK) return rc;
    uint32_t key_off = 0, name_off = 0;
    rc = append_raw_string(epg, key ? key : "", key_len, &key_off);
    if (rc != NUVIO_OK) return rc;
    rc = append_raw_string(epg, name ? name : "", name_len, &name_off);
    if (rc != NUVIO_OK) return rc;
    uint32_t idx = epg->channel_count++;
    NuvioChannel *ch = &epg->channels[idx];
    ch->key_off = key_off; ch->key_len = key_len;
    ch->name_off = name_off; ch->name_len = name_len;
    return (int32_t)idx;
}

int nuvio_epg_add_program(
    NuvioEpg *epg,
    uint32_t channel_idx,
    int64_t start_ms,
    int64_t stop_ms,
    const char *title, uint32_t title_len,
    const char *desc, uint32_t desc_len) {
    if (!epg || epg->finalized || channel_idx >= epg->channel_count || stop_ms < start_ms) return NUVIO_ERR_INVALID_ARG;
    if ((!title && title_len > 0) || (!desc && desc_len > 0)) return NUVIO_ERR_INVALID_ARG;
    int rc = ensure_programs(epg, epg->program_count + 1u);
    if (rc != NUVIO_OK) return rc;
    uint32_t t_off = 0, t_len = 0, d_off = 0, d_len = 0;
    rc = append_norm_ascii(epg, title ? title : "", title_len, &t_off, &t_len);
    if (rc != NUVIO_OK) return rc;
    rc = append_norm_ascii(epg, desc ? desc : "", desc_len, &d_off, &d_len);
    if (rc != NUVIO_OK) return rc;
    NuvioProgram *p = &epg->programs[epg->program_count++];
    p->start_ms = start_ms;
    p->stop_ms = stop_ms;
    p->channel_idx = channel_idx;
    p->flags = NUVIO_PROG_FLAG_ASCII_NORM;
    p->title_off = t_off; p->title_len = t_len;
    p->desc_off = d_off; p->desc_len = d_len;
    return NUVIO_OK;
}

static int cmp_program_start(const void *a, const void *b) {
    const NuvioProgram *pa = (const NuvioProgram *)a;
    const NuvioProgram *pb = (const NuvioProgram *)b;
    if (pa->start_ms < pb->start_ms) return -1;
    if (pa->start_ms > pb->start_ms) return 1;
    if (pa->stop_ms < pb->stop_ms) return -1;
    if (pa->stop_ms > pb->stop_ms) return 1;
    if (pa->channel_idx < pb->channel_idx) return -1;
    if (pa->channel_idx > pb->channel_idx) return 1;
    return 0;
}

static int build_max_stop_prefix(NuvioEpg *epg) {
    free(epg->max_stop_prefix);
    epg->max_stop_prefix = NULL;
    if (epg->program_count == 0) return NUVIO_OK;
    epg->max_stop_prefix = (int64_t *)malloc((size_t)epg->program_count * sizeof(int64_t));
    if (!epg->max_stop_prefix) return NUVIO_ERR_OOM;
    int64_t best = epg->programs[0].stop_ms;
    epg->max_stop_prefix[0] = best;
    for (uint32_t i = 1; i < epg->program_count; i++) {
        if (epg->programs[i].stop_ms > best) best = epg->programs[i].stop_ms;
        epg->max_stop_prefix[i] = best;
    }
    return NUVIO_OK;
}

int nuvio_epg_finalize(NuvioEpg *epg) {
    if (!epg) return NUVIO_ERR_INVALID_ARG;
    if (epg->finalized) return NUVIO_OK;
    if (epg->program_count > 1u) {
        qsort(epg->programs, epg->program_count, sizeof(NuvioProgram), cmp_program_start);
    }
    int rc = build_max_stop_prefix(epg);
    if (rc != NUVIO_OK) return rc;
    epg->finalized = 1;
    return NUVIO_OK;
}

int nuvio_epg_stats(const NuvioEpg *epg, NuvioEpgStats *out) {
    if (!epg || !out) return NUVIO_ERR_INVALID_ARG;
    out->channel_count = epg->channel_count;
    out->program_count = epg->program_count;
    out->string_bytes = epg->string_used;
    out->finalized = epg->finalized;
    return NUVIO_OK;
}

const NuvioChannel *nuvio_epg_channel(const NuvioEpg *epg, uint32_t idx) {
    if (!epg || idx >= epg->channel_count) return NULL;
    return &epg->channels[idx];
}

const NuvioProgram *nuvio_epg_program(const NuvioEpg *epg, uint32_t idx) {
    if (!epg || idx >= epg->program_count) return NULL;
    return &epg->programs[idx];
}

const char *nuvio_epg_string(const NuvioEpg *epg, uint32_t off) {
    if (!epg || (size_t)off >= epg->string_used) return NULL;
    return (const char *)(epg->strings + off);
}

/* First index where max_stop_prefix[i] > from_ms. */
static uint32_t first_possible_overlap(const NuvioEpg *epg, int64_t from_ms) {
    uint32_t lo = 0, hi = epg->program_count;
    while (lo < hi) {
        uint32_t mid = lo + (hi - lo) / 2u;
        if (epg->max_stop_prefix[mid] <= from_ms) lo = mid + 1u;
        else hi = mid;
    }
    return lo;
}

int32_t nuvio_epg_query_window(
    const NuvioEpg *epg,
    int64_t from_ms,
    int64_t to_ms,
    uint32_t *out_indices,
    uint32_t out_cap) {
    if (!epg || !epg->finalized || to_ms < from_ms) return NUVIO_ERR_INVALID_ARG;
    if (!out_indices && out_cap > 0) return NUVIO_ERR_INVALID_ARG;
    if (epg->program_count == 0) return 0;
    uint32_t i = first_possible_overlap(epg, from_ms);
    int32_t found = 0;
    for (; i < epg->program_count; i++) {
        const NuvioProgram *p = &epg->programs[i];
        if (p->start_ms >= to_ms) break;
        if (p->stop_ms > from_ms) {
            if ((uint32_t)found < out_cap) out_indices[found] = i;
            found++;
        }
    }
    return found;
}

int nuvio_epg_save(const NuvioEpg *epg, const char *path) {
    if (!epg || !epg->finalized || !path) return NUVIO_ERR_INVALID_ARG;
    FILE *fp = fopen(path, "wb");
    if (!fp) return NUVIO_ERR_IO;
    SnapshotHeader hdr;
    hdr.magic = NUVIO_SPORTS_MAGIC;
    hdr.version = NUVIO_SPORTS_CORE_VERSION;
    hdr.channel_count = epg->channel_count;
    hdr.program_count = epg->program_count;
    hdr.string_bytes = (uint64_t)epg->string_used;
    hdr.channel_size = (uint32_t)sizeof(NuvioChannel);
    hdr.program_size = (uint32_t)sizeof(NuvioProgram);
    int ok = fwrite(&hdr, sizeof(hdr), 1, fp) == 1;
    if (ok && epg->channel_count > 0) {
        ok = fwrite(epg->channels, sizeof(NuvioChannel), epg->channel_count, fp) == epg->channel_count;
    }
    if (ok && epg->program_count > 0) {
        ok = fwrite(epg->programs, sizeof(NuvioProgram), epg->program_count, fp) == epg->program_count;
    }
    if (ok && epg->string_used > 0) {
        ok = fwrite(epg->strings, 1, epg->string_used, fp) == epg->string_used;
    }
    if (fclose(fp) != 0) ok = 0;
    return ok ? NUVIO_OK : NUVIO_ERR_IO;
}

static int valid_span(uint32_t off, uint32_t len, size_t total) {
    return (size_t)off <= total && (size_t)len < total - (size_t)off;
}

NuvioEpg *nuvio_epg_load(const char *path, int *out_err) {
    if (out_err) *out_err = NUVIO_OK;
    if (!path) { if (out_err) *out_err = NUVIO_ERR_INVALID_ARG; return NULL; }
    FILE *fp = fopen(path, "rb");
    if (!fp) { if (out_err) *out_err = NUVIO_ERR_IO; return NULL; }

    SnapshotHeader hdr;
    if (fread(&hdr, sizeof(hdr), 1, fp) != 1 ||
        hdr.magic != NUVIO_SPORTS_MAGIC ||
        hdr.version != NUVIO_SPORTS_CORE_VERSION ||
        hdr.channel_size != (uint32_t)sizeof(NuvioChannel) ||
        hdr.program_size != (uint32_t)sizeof(NuvioProgram) ||
        hdr.channel_count > MAX_CHANNELS ||
        hdr.program_count > MAX_PROGRAMS ||
        hdr.string_bytes > MAX_STRING_BYTES) {
        fclose(fp);
        if (out_err) *out_err = NUVIO_ERR_FORMAT;
        return NULL;
    }

    NuvioEpg *epg = nuvio_epg_create(hdr.channel_count, hdr.program_count, (size_t)hdr.string_bytes);
    if (!epg) { fclose(fp); if (out_err) *out_err = NUVIO_ERR_OOM; return NULL; }

    int ok = 1;
    if (hdr.channel_count > 0) {
        ok = fread(epg->channels, sizeof(NuvioChannel), hdr.channel_count, fp) == hdr.channel_count;
        epg->channel_count = hdr.channel_count;
    }
    if (ok && hdr.program_count > 0) {
        ok = fread(epg->programs, sizeof(NuvioProgram), hdr.program_count, fp) == hdr.program_count;
        epg->program_count = hdr.program_count;
    }
    if (ok && hdr.string_bytes > 0) {
        ok = fread(epg->strings, 1, (size_t)hdr.string_bytes, fp) == (size_t)hdr.string_bytes;
        epg->string_used = (size_t)hdr.string_bytes;
    }
    fclose(fp);
    if (!ok) { nuvio_epg_destroy(epg); if (out_err) *out_err = NUVIO_ERR_IO; return NULL; }

    /* Validate all arena offsets and sort invariant before exposing to callers. */
    for (uint32_t i = 0; i < epg->channel_count; i++) {
        const NuvioChannel *c = &epg->channels[i];
        if (!valid_span(c->key_off, c->key_len, epg->string_used) ||
            !valid_span(c->name_off, c->name_len, epg->string_used)) {
            nuvio_epg_destroy(epg);
            if (out_err) *out_err = NUVIO_ERR_FORMAT;
            return NULL;
        }
    }
    for (uint32_t i = 0; i < epg->program_count; i++) {
        const NuvioProgram *p = &epg->programs[i];
        if (p->channel_idx >= epg->channel_count || p->stop_ms < p->start_ms ||
            !valid_span(p->title_off, p->title_len, epg->string_used) ||
            !valid_span(p->desc_off, p->desc_len, epg->string_used) ||
            (i > 0 && p->start_ms < epg->programs[i - 1].start_ms)) {
            nuvio_epg_destroy(epg);
            if (out_err) *out_err = NUVIO_ERR_FORMAT;
            return NULL;
        }
    }
    int rc = build_max_stop_prefix(epg);
    if (rc != NUVIO_OK) { nuvio_epg_destroy(epg); if (out_err) *out_err = rc; return NULL; }
    epg->finalized = 1;
    return epg;
}

static inline int symbol_u8(uint8_t c) {
    if (c == ' ') return 0;
    if (c >= 'a' && c <= 'z') return 1 + (int)(c - 'a');
    if (c >= '0' && c <= '9') return 27 + (int)(c - '0');
    return -1;
}

static inline int32_t ac_edge_target(const NuvioMatcher *m, int32_t node, int key) {
    int32_t dense_idx = m->node[node].dense;
    if (dense_idx >= 0) return m->dense[dense_idx * ALPHABET + key];
    for (int32_t e = m->node[node].edge; e >= 0; e = m->edge[e].next) {
        if (m->edge[e].symbol == key) return m->edge[e].target;
    }
    return -1;
}

static void ac_init_node(AcNode *node) {
    node->edge = -1; node->fail = 0; node->terminal = -1; node->output = -1; node->dense = -1;
}

void nuvio_matcher_destroy(NuvioMatcher *matcher) {
    if (!matcher) return;
    free(matcher->node);
    free(matcher->edge);
    free(matcher->dense);
    free(matcher->length);
    free(matcher);
}

NuvioMatcher *nuvio_matcher_create(const char *const *terms, uint32_t term_count, int *out_err) {
    if (out_err) *out_err = NUVIO_OK;
    if (!terms || term_count == 0 || term_count > MAX_TERMS) {
        if (out_err) *out_err = NUVIO_ERR_INVALID_ARG;
        return NULL;
    }
    uint32_t total = 0;
    for (uint32_t i = 0; i < term_count; i++) {
        if (!terms[i]) { if (out_err) *out_err = NUVIO_ERR_INVALID_ARG; return NULL; }
        size_t n = strlen(terms[i]);
        if (n == 0 || n > MAX_TERM_CHARS - total) {
            if (out_err) *out_err = NUVIO_ERR_INVALID_ARG;
            return NULL;
        }
        total += (uint32_t)n;
    }
    NuvioMatcher *m = (NuvioMatcher *)calloc(1, sizeof(NuvioMatcher));
    if (!m) { if (out_err) *out_err = NUVIO_ERR_OOM; return NULL; }
    int32_t cap = (int32_t)total + 1;
    m->node = (AcNode *)malloc((size_t)cap * sizeof(AcNode));
    m->edge = (AcEdge *)malloc((size_t)total * sizeof(AcEdge));
    m->length = (int32_t *)malloc((size_t)term_count * sizeof(int32_t));
    if (!m->node || !m->edge || !m->length) {
        nuvio_matcher_destroy(m);
        if (out_err) *out_err = NUVIO_ERR_OOM;
        return NULL;
    }
    ac_init_node(&m->node[0]);
    m->nodes = 1;
    for (uint32_t i = 0; i < term_count; i++) {
        const uint8_t *text = (const uint8_t *)terms[i];
        int32_t n = (int32_t)strlen(terms[i]);
        m->length[i] = n;
        int32_t cur = 0;
        for (int32_t p = 0; p < n; p++) {
            int key = symbol_u8(text[p]);
            if (key < 0 || (text[p] == ' ' && (p == 0 || p == n - 1 || text[p - 1] == ' '))) {
                nuvio_matcher_destroy(m);
                if (out_err) *out_err = NUVIO_ERR_INVALID_ARG;
                return NULL;
            }
            int32_t child = ac_edge_target(m, cur, key);
            if (child < 0) {
                child = m->nodes++;
                ac_init_node(&m->node[child]);
                AcEdge *edge = &m->edge[m->edges];
                edge->symbol = key;
                edge->target = child;
                edge->next = m->node[cur].edge;
                m->node[cur].edge = m->edges++;
            }
            cur = child;
        }
        if (m->node[cur].terminal >= 0) {
            nuvio_matcher_destroy(m);
            if (out_err) *out_err = NUVIO_ERR_INVALID_ARG;
            return NULL;
        }
        m->node[cur].terminal = (int32_t)i;
    }

    int32_t dense_count = 0;
    for (int32_t v = 0; v < m->nodes && dense_count < MAX_DENSE_NODES; v++) {
        int deg = 0;
        for (int32_t e = m->node[v].edge; e >= 0; e = m->edge[e].next) deg++;
        if (v == 0 || deg >= DENSE_EDGE_THRESHOLD) m->node[v].dense = dense_count++;
    }
    if (dense_count > 0) {
        m->dense = (int32_t *)malloc((size_t)dense_count * ALPHABET * sizeof(int32_t));
        if (!m->dense) { nuvio_matcher_destroy(m); if (out_err) *out_err = NUVIO_ERR_OOM; return NULL; }
        m->dense_count = dense_count;
        for (int32_t i = 0; i < dense_count * ALPHABET; i++) m->dense[i] = -1;
        for (int32_t v = 0; v < m->nodes; v++) {
            int32_t idx = m->node[v].dense;
            if (idx < 0) continue;
            int32_t *row = m->dense + idx * ALPHABET;
            for (int32_t e = m->node[v].edge; e >= 0; e = m->edge[e].next) {
                row[m->edge[e].symbol] = m->edge[e].target;
            }
        }
    }

    int32_t *queue = (int32_t *)malloc((size_t)m->nodes * sizeof(int32_t));
    if (!queue) { nuvio_matcher_destroy(m); if (out_err) *out_err = NUVIO_ERR_OOM; return NULL; }
    int32_t head = 0, tail = 0;
    for (int32_t e = m->node[0].edge; e >= 0; e = m->edge[e].next) queue[tail++] = m->edge[e].target;
    while (head < tail) {
        int32_t v = queue[head++];
        for (int32_t e = m->node[v].edge; e >= 0; e = m->edge[e].next) {
            int32_t child = m->edge[e].target;
            int key = m->edge[e].symbol;
            int32_t f = m->node[v].fail;
            int32_t target = ac_edge_target(m, f, key);
            while (f != 0 && target < 0) { f = m->node[f].fail; target = ac_edge_target(m, f, key); }
            m->node[child].fail = target < 0 ? 0 : target;
            int32_t failure = m->node[child].fail;
            m->node[child].output = m->node[failure].terminal >= 0 ? failure : m->node[failure].output;
            queue[tail++] = child;
        }
    }
    free(queue);
    return m;
}

int nuvio_matcher_matches_norm(const NuvioMatcher *matcher, const uint8_t *norm, uint32_t len) {
    if (!matcher || !norm || len == 0) return 0;
    int32_t state = 0;
    for (uint32_t p = 0; p < len; p++) {
        int key = symbol_u8(norm[p]);
        if (key < 0) { state = 0; continue; }
        int32_t child = ac_edge_target(matcher, state, key);
        while (state != 0 && child < 0) {
            state = matcher->node[state].fail;
            child = ac_edge_target(matcher, state, key);
        }
        state = child < 0 ? 0 : child;
        uint32_t end = p + 1u;
        if (end >= len || norm[end] != ' ') continue;
        int32_t output = matcher->node[state].terminal >= 0 ? state : matcher->node[state].output;
        while (output >= 0) {
            int32_t term = matcher->node[output].terminal;
            int32_t start = (int32_t)end - matcher->length[term];
            if (start > 0 && norm[start - 1] == ' ') return 1;
            output = matcher->node[output].output;
        }
    }
    return 0;
}

int32_t nuvio_epg_scan_window(
    const NuvioEpg *epg,
    const NuvioMatcher *matcher,
    int64_t from_ms,
    int64_t to_ms,
    uint32_t *out_indices,
    uint32_t out_cap) {
    if (!epg || !epg->finalized || !matcher || to_ms < from_ms) return NUVIO_ERR_INVALID_ARG;
    if (!out_indices && out_cap > 0) return NUVIO_ERR_INVALID_ARG;
    if (epg->program_count == 0) return 0;
    uint32_t i = first_possible_overlap(epg, from_ms);
    int32_t found = 0;
    for (; i < epg->program_count; i++) {
        const NuvioProgram *p = &epg->programs[i];
        if (p->start_ms >= to_ms) break;
        if (p->stop_ms <= from_ms) continue;
        const uint8_t *title = epg->strings + p->title_off;
        const uint8_t *desc = epg->strings + p->desc_off;
        if (nuvio_matcher_matches_norm(matcher, title, p->title_len) ||
            nuvio_matcher_matches_norm(matcher, desc, p->desc_len)) {
            if ((uint32_t)found < out_cap) out_indices[found] = i;
            found++;
        }
    }
    return found;
}
