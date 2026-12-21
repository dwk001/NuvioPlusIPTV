/* Batched ASCII Sports prefilter; managed code owns Unicode fallback and scoring. */
#include <jni.h>
#include <pthread.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <limits.h>

#define MAX_TERMS 4096
#define MAX_TERM_CHARS 262144
#define MAX_ROWS 256
#define MAX_CHARS 65536
#define MAX_ROW_CHARS 8192
#define ALPHABET 37
#define DENSE_EDGE_THRESHOLD 4
#define MAX_DENSE_NODES 2048

typedef struct { int edge, fail, terminal, output, dense; } Node;
typedef struct { int symbol, target, next; } Edge;
typedef struct Dictionary {
    jlong handle;
    int nodes, edges, capacity, dense_count;
    int refs, removed;
    Node *node;
    Edge *edge;
    int32_t *dense; /* flat dense_count * ALPHABET transition table for high-degree nodes */
    int *length;
    struct Dictionary *next;
} Dictionary;
typedef struct { int row, title_length, description_length; uint8_t *title, *description; } Result;

static pthread_mutex_t registry_mutex = PTHREAD_MUTEX_INITIALIZER;
static Dictionary *registry;
static uint64_t next_handle = 1;
static jclass g_object_class = NULL;
static jclass g_string_class = NULL;

static void error(JNIEnv *env, const char *type, const char *message) {
    if ((*env)->ExceptionCheck(env)) return;
    jclass cls = (*env)->FindClass(env, type);
    if (cls) { (*env)->ThrowNew(env, cls, message); (*env)->DeleteLocalRef(env, cls); }
}
static void invalid(JNIEnv *env, const char *message) { error(env, "java/lang/IllegalArgumentException", message); }
static void oom(JNIEnv *env) { error(env, "java/lang/OutOfMemoryError", "Bounded native Sports allocation failed"); }
static void destroy_dictionary(Dictionary *d) {
    if (d) { free(d->node); free(d->edge); free(d->dense); free(d->length); free(d); }
}
static inline int symbol_u8(uint8_t c) {
    if (c == ' ') return 0;
    if (c >= 'a' && c <= 'z') return 1 + (int)(c - 'a');
    if (c >= '0' && c <= '9') return 27 + (int)(c - '0');
    return -1;
}
static inline int edge_target(const Dictionary *d, int node, int key) {
    int dense_idx = d->node[node].dense;
    if (dense_idx >= 0) return d->dense[dense_idx * ALPHABET + key];
    for (int e = d->node[node].edge; e >= 0; e = d->edge[e].next)
        if (d->edge[e].symbol == key) return d->edge[e].target;
    return -1;
}
static void initialize_node(Node *node) {
    node->edge = -1; node->fail = 0; node->terminal = -1; node->output = -1; node->dense = -1;
}
static Dictionary *lookup_locked(jlong handle) {
    for (Dictionary *d = registry; d; d = d->next)
        if (d->handle == handle) return d;
    return NULL;
}
static void release_dictionary(Dictionary *d) {
    int free_now = 0;
    pthread_mutex_lock(&registry_mutex);
    if (--d->refs == 0 && d->removed) free_now = 1;
    pthread_mutex_unlock(&registry_mutex);
    if (free_now) destroy_dictionary(d);
}
static int ensure_cached_classes(JNIEnv *env) {
    pthread_mutex_lock(&registry_mutex);
    jclass obj = g_object_class;
    jclass str = g_string_class;
    pthread_mutex_unlock(&registry_mutex);
    if (obj && str) return 1;

    jclass local_obj = (*env)->FindClass(env, "java/lang/Object");
    if (!local_obj) return 0;
    jclass local_str = (*env)->FindClass(env, "java/lang/String");
    if (!local_str) { (*env)->DeleteLocalRef(env, local_obj); return 0; }
    jclass global_obj = (jclass)(*env)->NewGlobalRef(env, local_obj);
    jclass global_str = (jclass)(*env)->NewGlobalRef(env, local_str);
    (*env)->DeleteLocalRef(env, local_obj);
    (*env)->DeleteLocalRef(env, local_str);
    if (!global_obj || !global_str) {
        if (global_obj) (*env)->DeleteGlobalRef(env, global_obj);
        if (global_str) (*env)->DeleteGlobalRef(env, global_str);
        return 0;
    }
    pthread_mutex_lock(&registry_mutex);
    if (!g_object_class) g_object_class = global_obj; else (*env)->DeleteGlobalRef(env, global_obj);
    if (!g_string_class) g_string_class = global_str; else (*env)->DeleteGlobalRef(env, global_str);
    pthread_mutex_unlock(&registry_mutex);
    return 1;
}

static int build_dense_tables(Dictionary *d) {
    int count = 0;
    for (int v = 0; v < d->nodes && count < MAX_DENSE_NODES; v++) {
        int deg = 0;
        for (int e = d->node[v].edge; e >= 0; e = d->edge[e].next) deg++;
        if (v == 0 || deg >= DENSE_EDGE_THRESHOLD) {
            d->node[v].dense = count++;
        }
    }
    if (count == 0) return 1;
    d->dense = (int32_t *)malloc((size_t)count * ALPHABET * sizeof(int32_t));
    if (!d->dense) return 0;
    d->dense_count = count;
    for (int i = 0; i < count * ALPHABET; i++) d->dense[i] = -1;
    for (int v = 0; v < d->nodes; v++) {
        int idx = d->node[v].dense;
        if (idx < 0) continue;
        int32_t *row = d->dense + idx * ALPHABET;
        for (int e = d->node[v].edge; e >= 0; e = d->edge[e].next) {
            row[d->edge[e].symbol] = d->edge[e].target;
        }
    }
    return 1;
}

JNIEXPORT jlong JNICALL Java_com_nuvio_tv_livetv_sports_SportsTextNative_nativeCreate(JNIEnv *env, jclass cls, jobjectArray terms) {
    (void)cls;
    if (!terms) { invalid(env, "Terms cannot be null"); return 0; }
    jsize count = (*env)->GetArrayLength(env, terms);
    if (count < 1 || count > MAX_TERMS) { invalid(env, "Use1..4096normalized terms"); return 0; }
    int total = 0;
    for (jsize i = 0; i < count; i++) {
        jstring term = (jstring)(*env)->GetObjectArrayElement(env, terms, i);
        if (!term) { invalid(env, "Null normalized term"); return 0; }
        jsize n = (*env)->GetStringLength(env, term);
        (*env)->DeleteLocalRef(env, term);
        if (n < 1 || n > MAX_TERM_CHARS - total) { invalid(env, "Normalized dictionary exceeds262144characters"); return 0; }
        total += n;
    }
    Dictionary *d = (Dictionary *)calloc(1, sizeof(*d));
    if (!d) { oom(env); return 0; }
    d->capacity = total + 1;
    d->node = (Node *)malloc((size_t)d->capacity * sizeof(Node));
    d->edge = (Edge *)malloc((size_t)total * sizeof(Edge));
    d->length = (int *)malloc((size_t)count * sizeof(int));
    if (!d->node || !d->edge || !d->length) { destroy_dictionary(d); oom(env); return 0; }
    initialize_node(&d->node[0]); d->nodes = 1;
    int copied = 0;
    for (jsize i = 0; i < count; i++) {
        jstring term = (jstring)(*env)->GetObjectArrayElement(env, terms, i);
        if (!term) { destroy_dictionary(d); invalid(env, "Null normalized term"); return 0; }
        jsize n = (*env)->GetStringLength(env, term);
        if (n < 1 || n > total - copied) {
            (*env)->DeleteLocalRef(env, term); destroy_dictionary(d);
            invalid(env, "Dictionary changed beyond its validated character budget"); return 0;
        }
        copied += n;
        const jchar *text = (*env)->GetStringChars(env, term, NULL);
        if (!text) { (*env)->DeleteLocalRef(env, term); destroy_dictionary(d); return 0; }
        d->length[i] = n;
        int current = 0, valid = 1;
        for (jsize p = 0; p < n; p++) {
            if (text[p] >= 128) { valid = 0; break; }
            int key = symbol_u8((uint8_t)text[p]);
            if (key < 0 || (text[p] == ' ' && (p == 0 || p == n - 1 || text[p - 1] == ' '))) { valid = 0; break; }
            int child = edge_target(d, current, key);
            if (child < 0) {
                if (d->nodes >= d->capacity || d->edges >= total) { valid = 0; break; }
                child = d->nodes++; initialize_node(&d->node[child]);
                Edge *edge = &d->edge[d->edges];
                edge->symbol = key; edge->target = child;
                edge->next = d->node[current].edge; d->node[current].edge = d->edges++;
            }
            current = child;
        }
        (*env)->ReleaseStringChars(env, term, text); (*env)->DeleteLocalRef(env, term);
        if (!valid || d->node[current].terminal >= 0) {
            destroy_dictionary(d);
            invalid(env, "Terms must be unique normalized lowercase ASCII words/phrases"); return 0;
        }
        d->node[current].terminal = i;
    }
    if (!build_dense_tables(d)) { destroy_dictionary(d); oom(env); return 0; }
    int *queue = (int *)malloc((size_t)d->nodes * sizeof(int));
    if (!queue) { destroy_dictionary(d); oom(env); return 0; }
    int head = 0, tail = 0;
    for (int e = d->node[0].edge; e >= 0; e = d->edge[e].next) queue[tail++] = d->edge[e].target;
    while (head < tail) {
        int v = queue[head++];
        for (int e = d->node[v].edge; e >= 0; e = d->edge[e].next) {
            int child = d->edge[e].target, key = d->edge[e].symbol, f = d->node[v].fail;
            int target = edge_target(d, f, key);
            while (f != 0 && target < 0) { f = d->node[f].fail; target = edge_target(d, f, key); }
            d->node[child].fail = target < 0 ? 0 : target;
            int failure = d->node[child].fail;
            d->node[child].output = d->node[failure].terminal >= 0 ? failure : d->node[failure].output;
            queue[tail++] = child;
        }
    }
    free(queue);
    pthread_mutex_lock(&registry_mutex);
    int live = 0; for (Dictionary *it = registry; it; it = it->next) live++;
    if (live >= 16 || next_handle > (uint64_t)INT64_MAX) {
        pthread_mutex_unlock(&registry_mutex); destroy_dictionary(d);
        invalid(env, "Too many live native dictionaries"); return 0;
    }
    d->handle = (jlong)next_handle++; d->next = registry; registry = d;
    jlong handle = d->handle;
    pthread_mutex_unlock(&registry_mutex);
    return handle;
}

JNIEXPORT void JNICALL Java_com_nuvio_tv_livetv_sports_SportsTextNative_nativeDestroy(JNIEnv *env, jclass cls, jlong handle) {
    (void)cls;
    if (handle == 0) return;
    int free_now = 0;
    pthread_mutex_lock(&registry_mutex);
    Dictionary **link = &registry;
    while (*link && (*link)->handle != handle) link = &(*link)->next;
    Dictionary *d = *link;
    if (d) {
        *link = d->next;
        d->removed = 1;
        if (d->refs == 0) free_now = 1;
    }
    pthread_mutex_unlock(&registry_mutex);
    if (!d) { invalid(env, "Closed or invalid native dictionary handle"); return; }
    if (free_now) destroy_dictionary(d);
}

static int is_letter(jchar c) { return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z'); }
static int is_alnum(jchar c) { return is_letter(c) || (c >= '0' && c <= '9'); }

/* Byte-for-byte ASCII equivalent of current SportsCatalog.asciiNorm(SportsCatalog.joinInitials(s))
 * into a caller-provided scratch buffer: dotted single letters ("N.E.C.") are joined ("nec"). */
static inline int normalize_u8(const jchar *input, int length, uint8_t *out) {
    int n = 1, space = 1;
    out[0] = ' ';
    for (int i = 0; i < length; i++) {
        if (is_letter(input[i]) && (i == 0 || !is_alnum(input[i - 1]))) {
            int j = i, last = i, count = 0;
            while (j < length && is_letter(input[j]) && (j + 1 == length || !is_alnum(input[j + 1]))) {
                count++; last = j;
                if (j + 2 < length && input[j + 1] == '.' && is_letter(input[j + 2])) j += 2; else break;
            }
            if (count >= 2) {
                for (int k = i; k <= last; k += 2) {
                    uint8_t l = (uint8_t)input[k];
                    if (l >= 'A' && l <= 'Z') l = (uint8_t)(l + 32);
                    out[n++] = l;
                }
                space = 0; i = last; continue;
            }
        }
        /* Anything outside ASCII separates words; narrowing it directly could turn it into a letter. */
        uint8_t c = input[i] < 128 ? (uint8_t)input[i] : 0;
        if (c >= 'A' && c <= 'Z') c = (uint8_t)(c + 32);
        if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) { out[n++] = c; space = 0; }
        else if (c == '&') {
            if (!space) out[n++] = ' ';
            out[n++] = 'a'; out[n++] = 'n'; out[n++] = 'd'; out[n++] = ' ';
            space = 1;
        } else if (!space) { out[n++] = ' '; space = 1; }
    }
    if (!space || n == 1) out[n++] = ' ';
    return n;
}

static int scan_u8(const Dictionary *d, const uint8_t *text, int length) {
    int state = 0;
    for (int p = 0; p < length; p++) {
        int key = symbol_u8(text[p]);
        if (key < 0) { state = 0; continue; }
        int child = edge_target(d, state, key);
        while (state != 0 && child < 0) { state = d->node[state].fail; child = edge_target(d, state, key); }
        state = child < 0 ? 0 : child;
        /* No whole-word match can end inside a word. Avoid walking long suffix
           output chains at each character of an unbroken, nonmatching title. */
        int end = p + 1;
        if (end >= length || text[end] != ' ') continue;
        int output = d->node[state].terminal >= 0 ? state : d->node[state].output;
        while (output >= 0) {
            int term = d->node[output].terminal, start = end - d->length[term];
            if (start > 0 && text[start - 1] == ' ') return 1;
            output = d->node[output].output;
        }
    }
    return 0;
}

static void free_results(Result *result, int rows) {
    for (int i = 0; i < rows; i++) { free(result[i].title); free(result[i].description); }
}

static jstring new_ascii_string(JNIEnv *env, const uint8_t *src, int len, jchar *widen_buf) {
    for (int i = 0; i < len; i++) widen_buf[i] = (jchar)src[i];
    return (*env)->NewString(env, widen_buf, len);
}

JNIEXPORT jobjectArray JNICALL Java_com_nuvio_tv_livetv_sports_SportsTextNative_nativeBatch(
    JNIEnv *env, jclass cls, jlong handle, jcharArray packed, jint used, jintArray offsets, jintArray title_lengths,
    jintArray description_lengths, jint rows) {
    (void)cls;
    if (!packed || !offsets || !title_lengths || !description_lengths || rows < 0 || rows > MAX_ROWS || used < 0 || used > MAX_CHARS
        || used > (*env)->GetArrayLength(env, packed) || rows > (*env)->GetArrayLength(env, offsets)
        || rows > (*env)->GetArrayLength(env, title_lengths) || rows > (*env)->GetArrayLength(env, description_lengths)) {
        invalid(env, "Invalid bounded Sports batch dimensions"); return NULL;
    }
    jint start[MAX_ROWS], titles[MAX_ROWS], descriptions[MAX_ROWS];
    (*env)->GetIntArrayRegion(env, offsets, 0, rows, start);
    if ((*env)->ExceptionCheck(env)) return NULL;
    (*env)->GetIntArrayRegion(env, title_lengths, 0, rows, titles);
    if ((*env)->ExceptionCheck(env)) return NULL;
    (*env)->GetIntArrayRegion(env, description_lengths, 0, rows, descriptions);
    if ((*env)->ExceptionCheck(env)) return NULL;
    int max_title = 0, max_desc = 0;
    for (int i = 0; i < rows; i++) {
        if (start[i] < 0 || titles[i] < 0 || descriptions[i] < 0 || titles[i] > MAX_ROW_CHARS - descriptions[i]
            || start[i] > used || titles[i] > used - start[i] || descriptions[i] > used - start[i] - titles[i]) {
            invalid(env, "Out-of-range Sports row slice"); return NULL;
        }
        if (titles[i] > max_title) max_title = titles[i];
        if (descriptions[i] > max_desc) max_desc = descriptions[i];
    }
    jchar *text = (jchar *)malloc((size_t)(used ? used : 1) * sizeof(jchar));
    if (!text) { oom(env); return NULL; }
    (*env)->GetCharArrayRegion(env, packed, 0, used, text);
    if ((*env)->ExceptionCheck(env)) { free(text); return NULL; }
    for (int i = 0; i < used; i++) {
        if (text[i] >= 128) { free(text); invalid(env, "NonASCII input must use the actual Kotlin fallback"); return NULL; }
    }

    size_t cap_t = (size_t)max_title * 4 + 2;
    size_t cap_d = (size_t)max_desc * 4 + 2;
    uint8_t *nt_buf = (uint8_t *)malloc(cap_t);
    uint8_t *nd_buf = (uint8_t *)malloc(cap_d);
    if (!nt_buf || !nd_buf) { free(nt_buf); free(nd_buf); free(text); oom(env); return NULL; }

    /* Hold the mutex only to acquire a refcount; scan lock-free across cores. */
    pthread_mutex_lock(&registry_mutex);
    Dictionary *d = lookup_locked(handle);
    if (!d) {
        pthread_mutex_unlock(&registry_mutex);
        free(nt_buf); free(nd_buf); free(text);
        invalid(env, "Closed or invalid native dictionary handle"); return NULL;
    }
    d->refs++;
    pthread_mutex_unlock(&registry_mutex);

    Result result[MAX_ROWS]; memset(result, 0, sizeof(result));
    int count = 0, failed = 0, max_out = 0;
    for (int i = 0; i < rows; i++) {
        int nt_len = normalize_u8(text + start[i], titles[i], nt_buf);
        int nd_len = normalize_u8(text + start[i] + titles[i], descriptions[i], nd_buf);
        if (!scan_u8(d, nt_buf, nt_len) && !scan_u8(d, nd_buf, nd_len)) continue;
        uint8_t *nt_copy = (uint8_t *)malloc((size_t)nt_len);
        uint8_t *nd_copy = (uint8_t *)malloc((size_t)nd_len);
        if (!nt_copy || !nd_copy) { free(nt_copy); free(nd_copy); failed = 1; break; }
        memcpy(nt_copy, nt_buf, (size_t)nt_len);
        memcpy(nd_copy, nd_buf, (size_t)nd_len);
        Result *r = &result[count++];
        r->row = i; r->title = nt_copy; r->description = nd_copy;
        r->title_length = nt_len; r->description_length = nd_len;
        if (nt_len > max_out) max_out = nt_len;
        if (nd_len > max_out) max_out = nd_len;
    }
    release_dictionary(d);
    free(nt_buf); free(nd_buf); free(text);
    if (failed) { free_results(result, count); oom(env); return NULL; }
    if (!ensure_cached_classes(env)) { free_results(result, count); return NULL; }

    jobjectArray output = (*env)->NewObjectArray(env, 3, g_object_class, NULL);
    if (!output) { free_results(result, count); return NULL; }
    jintArray ids = (*env)->NewIntArray(env, count);
    if (!ids) { free_results(result, count); return NULL; }
    jobjectArray names = (*env)->NewObjectArray(env, count, g_string_class, NULL);
    if (!names) { free_results(result, count); return NULL; }
    jobjectArray descs = (*env)->NewObjectArray(env, count, g_string_class, NULL);
    if (!descs) { free_results(result, count); return NULL; }

    jchar *widen = count > 0 ? (jchar *)malloc((size_t)(max_out ? max_out : 1) * sizeof(jchar)) : NULL;
    if (count > 0 && !widen) { free_results(result, count); oom(env); return NULL; }

    jint rows_out[MAX_ROWS];
    for (int i = 0; i < count; i++) {
        rows_out[i] = result[i].row;
        jstring nt = new_ascii_string(env, result[i].title, result[i].title_length, widen);
        if (!nt) { free(widen); free_results(result, count); return NULL; }
        jstring nd = new_ascii_string(env, result[i].description, result[i].description_length, widen);
        if (!nd) { (*env)->DeleteLocalRef(env, nt); free(widen); free_results(result, count); return NULL; }
        (*env)->SetObjectArrayElement(env, names, i, nt);
        if ((*env)->ExceptionCheck(env)) { (*env)->DeleteLocalRef(env, nt); (*env)->DeleteLocalRef(env, nd); free(widen); free_results(result, count); return NULL; }
        (*env)->SetObjectArrayElement(env, descs, i, nd);
        if ((*env)->ExceptionCheck(env)) { (*env)->DeleteLocalRef(env, nt); (*env)->DeleteLocalRef(env, nd); free(widen); free_results(result, count); return NULL; }
        (*env)->DeleteLocalRef(env, nt); (*env)->DeleteLocalRef(env, nd);
        if ((*env)->ExceptionCheck(env)) { free(widen); free_results(result, count); return NULL; }
    }
    free(widen);
    (*env)->SetIntArrayRegion(env, ids, 0, count, rows_out);
    if ((*env)->ExceptionCheck(env)) { free_results(result, count); return NULL; }
    (*env)->SetObjectArrayElement(env, output, 0, ids);
    if ((*env)->ExceptionCheck(env)) { free_results(result, count); return NULL; }
    (*env)->SetObjectArrayElement(env, output, 1, names);
    if ((*env)->ExceptionCheck(env)) { free_results(result, count); return NULL; }
    (*env)->SetObjectArrayElement(env, output, 2, descs);
    if ((*env)->ExceptionCheck(env)) { free_results(result, count); return NULL; }
    free_results(result, count);
    return (*env)->ExceptionCheck(env) ? NULL : output;
}
