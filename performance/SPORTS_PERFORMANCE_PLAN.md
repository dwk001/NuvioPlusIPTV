# Sports Performance Plan (First Principles)

Branch base: `perf/sports-first-principles` (branched from `origin/performance-v2`).

## Goal

Minimize **CPU cycles**, **GPU draw/text-shaping work**, **heap/GC pressure**, and **input-to-frame latency** across the Sports section of Nuvio — starting on constrained Android TV hardware (e.g., Nvidia Shield) and keeping hot paths portable across Android, Windows, Linux, and macOS.

## First-Principles Framework

1. **Measure before guessing**: use `performance/compare.py`, `performance/guide.py`, `CanvasMotion` frame metrics, and unit tests to verify every change.
2. **Eliminate work per frame**: nothing that depends only on event/match data should be re-shaped, re-ellipsized, or re-measured inside a draw call.
3. **Eliminate work per row**: no heap allocations (`malloc`/`free`, temp `List`s, regex/split chains) inside inner EPG/channel loops.
4. **Shrink working sets**: represent 7-bit ASCII as `uint8_t`, not UTF-16 `jchar`; use flat arrays over linked lists and hash maps in hot paths.
5. **Never serialize parallel readers**: immutable read-only indices (like the Aho-Corasick dictionary) should be reference-counted, not protected by a global mutex for the entire batch scan.
6. **Own one source of truth per concern**: keep Compose for high-level navigation/scaffolding where useful, and move dense visual strips and CPU-heavy matching/indexing into cache-friendly flat structures.

## Language Evaluation: Rattle (Anthropic, Dec 2026)

We evaluated **Rattle** (`anthropics/rattle`) as a candidate for hot-path kernels.

- **What it is**: a Rust-like, dependently-typed systems language using the AnTT proof assistant to formally verify compiled binaries down to **x86-64 Linux** machine code.
- **Decision**: **Do not adopt for Nuvio right now.**
  - Formal verification targets **x86-64 Linux**, not **ARM64/ARMv7 Android TV** or Windows.
  - Released as an **unaudited, unmaintained research preview**, explicitly not intended for production use.
- **What we adopt from it**: its *design discipline* — flat bounded buffers, explicit preconditions at module boundaries, zero hidden allocations in hot kernels.
- **Practical implementation languages today**:
  - **C11 (NDK)** — already wired in `app/src/main/cpp/CMakeLists.txt` (`nuviosportstext`), zero new toolchain cost, targets every platform.
  - **Rust (optional Phase 3)** — strong candidate if we build a single shared cross-platform EPG/Sports engine consumed by Android TV and the Windows desktop app.

---

## Audited Bottlenecks & Phased Execution

### Phase 1 — Immediate Wins (Executing Now)

#### 1A. Native Sports Text Prefilter (`app/src/main/cpp/sports/sports_text.c`)
| Bottleneck | Impact | Fix |
| --- | --- | --- |
| Global `registry_mutex` held for the entire `nativeBatch` scan | Serializes parallel matching workers across up to 256 rows | Add atomic/mutex-guarded `refcount` on `Dictionary`; unlock before scanning, destroy when `refcount == 0` |
| 2× `malloc` + `free` per row inside the hot loop (`normalize()`) | Allocator overhead and fragmentation on every EPG row, even misses | Reuse caller-scoped scratch buffers for normalized title and description; only allocate on retained matches |
| UTF-16 (`jchar`) used for guaranteed 7-bit ASCII input | 2× memory bandwidth, 2× L1 cache footprint | Normalize and scan in `uint8_t` (1 byte/char); convert back to `jchar` only for retained matches |
| Linked-list `edge_target()` walk per character | Pointer chasing across up to 37 edges at shallow trie nodes | Precompute flat `int32_t root_next[37]` + dense transition tables for high-degree nodes (O(1) lookup) |
| `FindClass("java/lang/Object")` / `FindClass("java/lang/String")` per batch | Redundant JNI class lookups | Cache global refs on `JNI_OnLoad` / first use |

#### 1B. Canvas V2 Game Strip (`app/src/main/java/com/nuvio/tv/livetv/sports/TvGameStrip.kt`)
| Bottleneck | Impact | Fix |
| --- | --- | --- |
| `TextUtils.ellipsize()` + `paint.measureText()` inside the `Canvas` draw lambda | Up to ~48 text-shaping calls per frame for ~6 visible tiles | Pre-ellipsize, pre-measure width, and precompute baseline offsets once inside `Tile` |
| `LruCache(16)` recreated whenever `events`, `follows`, `matches`, `now`, `playing`, or `recordings` changes | Throws away all cached tiles every minute tick or partial match emit | Keep a persistent cache keyed by event identity + content inputs; invalidate only changed tiles or geometry changes |
| `isFakeBoldText = true` | Synthetic bolding is slower to rasterize and packs worse in the glyph atlas | Use `Typeface.DEFAULT_BOLD` directly |
| `remember(events, cursor)` mutating `cursor` | Unnecessary state writes during composition | Keep cursor sync clean and avoid invalidating draw unnecessarily |

#### 1C. Sports Matcher Allocation Churn (`app/src/main/java/com/nuvio/tv/livetv/sports/SportsMatcher.kt`)
| Bottleneck | Impact | Fix |
| --- | --- | --- |
| `nn.split(' ').filter { it.isNotEmpty() }.distinct()` per channel in `nameData()` | Allocates 3 temporary lists + boxed iterators per channel (tens of thousands of short-lived objects on large IPTV playlists) | Scan space-delimited tokens directly with index pointers + a reused per-channel `HashSet<String>` |

---

### Phase 2 — Next High-Impact Targets (Planned)

1. **Decouple `_now` minute ticks in `SportsViewModel.kt`**:
   - Currently `_now.map { it / 60_000L }.distinctUntilChanged()` triggers full `known` and `pageData` rebuilds every 60 seconds.
   - Split live clock/status formatting from structural list membership so minute ticks only refresh visible state badges instead of rebuilding full page sets.
2. **Extend native/Canvas drawing beyond `TvGameStrip`**:
   - Move the hero card, row headers, and standings table in `MyTeamsRows` to Canvas or custom `android.view.View` + `RenderNode` cached strips.
   - Avoid nested Compose `LazyRow` / `LazyColumn` overhead for fixed-geometry TV cards.
3. **Avoid full channel-list re-fingerprinting in `SportsMatcher.nameData()`**:
   - Pass a monotonic playlist/channel revision from `LiveTvRepository` instead of hashing every channel's `key` and `name` on every search.

---

### Phase 3 — Cross-Platform Native Core (`native/sports-core/`)

- **Implemented standalone C11 core** ([nuvio_sports_core.h](file:///c:/Users/dwk00/ZCodeProject/NuvioPlusIPTV/native/sports-core/nuvio_sports_core.h), [nuvio_sports_core.c](file:///c:/Users/dwk00/ZCodeProject/NuvioPlusIPTV/native/sports-core/nuvio_sports_core.c), [CMakeLists.txt](file:///c:/Users/dwk00/ZCodeProject/NuvioPlusIPTV/native/sports-core/CMakeLists.txt), [test_sports_core.c](file:///c:/Users/dwk00/ZCodeProject/NuvioPlusIPTV/native/sports-core/test_sports_core.c)):
  - Flat contiguous `uint8_t` string arena, `NuvioChannel[]`, `start_ms`-sorted `NuvioProgram[]`, and `max_stop_prefix[]` for O(log N + K) overlap queries.
  - Dense `int32_t[37]` Aho-Corasick matcher with exact `SportsCatalog.asciiNorm` parity.
  - Zero-allocation `nuvio_epg_scan_window()` combining window query + word-boundary matching in a single pass.
  - Validated binary snapshot persistence (`nuvio_epg_save()` / `nuvio_epg_load()`) for fast cold start.
- **Verified baseline (50,000 programs, 500 channels, Windows x64 MSVC Release `/O2 /W4`)**:
  - Arena size: **5.05 MiB**
  - Build (ingest + normalize + sort + index): **32.48 ms**
  - Cold snapshot load (with full bounds & sort validation): **16.74 ms**
  - Combined window + Aho-Corasick scan: **0.279 ms**
- **Android NDK `arm64-v8a`**: compiles cleanly (`-std=c11 -O2 -Wall -Wextra -Werror`, **16,752 bytes**, 0 warnings).
- **Next wiring step**: add a thin JNI wrapper for Android TV and a Node-API/FFI wrapper for `feat/windows-desktop` once Phase 2 lands.

---

## Verification Checklist

- [x] `sports_text.c` compiles cleanly with NDK `clang` (`aarch64-linux-android`, `-std=c11 -O2 -Wall -Wextra -Werror`).
- [x] Sports/Canvas Kotlin changes compile and relevant unit tests pass (`./gradlew`).
- [ ] No functional regressions in ASCII normalization parity with `SportsCatalog.asciiNorm`.
- [ ] Benchmark on Shield TV with `performance/compare.py` and `CanvasMotion` meter when device is attached:
  - Track median input-to-next-frame latency, slow frames, heap MiB, and EPG match duration.
