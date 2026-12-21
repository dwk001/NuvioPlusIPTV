# `nuvio_sports_core` (Phase 3 Cross-Platform Native Engine)

Standalone, zero-dependency **C11** EPG arena and Sports Aho-Corasick matching core designed to be shared across:

- **Android TV / mobile** (via JNI wrapper)
- **Windows / Linux / macOS desktop** (via Node-API / FFI for `feat/windows-desktop` or a native shell)

## Design

- **Flat contiguous arena**: one `uint8_t` string pool, one `NuvioChannel` array, one `start_ms`-sorted `NuvioProgram` array, and one `max_stop_prefix` array.
- **Exact ASCII normalization parity**: `SportsCatalog.asciiNorm` format (lowercase ASCII, `&` → ` and `, collapsed spaces, leading/trailing space).
- **O(log N + K) overlap queries**: `nuvio_epg_query_window()` uses binary search over `max_stop_prefix` with **zero heap allocation**.
- **Dense Aho-Corasick matcher**: `nuvio_matcher_create()` builds flat `int32_t[37]` transition tables for the root and high-degree nodes (`>= 4` edges), matching whole words/phrases in O(text length).
- **Combined zero-allocation scan**: `nuvio_epg_scan_window()` queries and matches directly inside the flat arena — no copying strings across JNI or JS boundaries.
- **Instant cold start**: `nuvio_epg_save()` / `nuvio_epg_load()` persists the flat binary snapshot with magic, version, struct-size, arena-span, and sort-order validation.

## Build & Test

```sh
cmake -S native/sports-core -B native/sports-core/build -DCMAKE_BUILD_TYPE=Release
cmake --build native/sports-core/build --config Release
ctest --test-dir native/sports-core/build -C Release --output-on-failure
```

For Android NDK (`arm64-v8a`), compile `nuvio_sports_core.c` with `aarch64-linux-android24-clang` and `-Wl,-z,max-page-size=16384`.
