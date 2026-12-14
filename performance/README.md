# Nuvio TV performance lab

Three independent Android packages compare directional navigation with identical fixture IDs and 96 locally generated JPEGs. They show a 24 by 40 catalog through a three-row, six-card window, with 120 ms focus motion and 150 ms hero settling. They use local debug signatures on release-optimized binaries. Never publish these as user updates.

## Build and measure

Install the Android SDK 36, JDK 17 or 21, Flutter 3.38.7 and Python 3 with Pillow. Run from the repository root on Windows. Use an authorized test TV, awake and not in use. Select the correct ABI with -Target. The script does not install the APKs.

```powershell
./performance/build.ps1 -Target android-arm64
adb -s $serial install -r performance/native/build/outputs/apk/release/NuvioNativeLab-release.apk
adb -s $serial install -r performance/compose/build/outputs/apk/release/NuvioComposeLab-release.apk
adb -s $serial install -r performance_flutter/build/app/outputs/flutter-apk/app-release.apk
python performance/compare.py $serial comparison.json
python performance/report.py comparison.json
python performance/guide.py $serial counts.json guide.json
```

The runner rotates order, force-stops only the named lab package for each cold process launch and checks final focus positions via process logs. Iteration zero warms file and shader caches. Run only one benchmark at a time. Android 11 SurfaceFlinger layer names and shell permissions were tested on Shield. A missing or truncated frame timeline invalidates the run. Never substitute missing measurements with zero.

Results use median Android Activity Manager TotalTime, median Android meminfo PSS, and the median of each direction's p90 presentation interval in milliseconds. Intervals include the delayed hero and may include idle gaps. They do not measure button latency, throughput of distinct selections or playback. No threshold is applied to production releases.

The guide test uses a JSON object with positive integer channels, groups, programmes and guide_days. It generates synthetic listings with 30-minute duration across a subset of channels. It measures isolated injected key-down timestamps against the next presented frame and checks all 50 cursor positions. It assumes no other animations, shell input or overlays. The guide is an index and drawing test without live decoding, provider data parsing, or focus accessibility. The 50 ms p95 goal remains a separate requirement.

The local-only optional sizing helper requires Python requests, defusedxml and Tk. It sends credentials only to the selected HTTPS provider and stores counts beside the script. Do not commit provider data or credentials.

## Canvas V2 device checks

Use an authorized Android TV running Canvas. Set ANDROID_HOME and put adb and javac on PATH. The runner uses SDK platform 35 and build tools 36.0.0. It temporarily copies a D-pad input helper to the device, removes it on exit, and resets only Canvas frame counters. It does not launch or install the app.

Run `python performance/hold.py SERIAL home` from the first poster in a populated Modern Home row. For `sports`, start 13 cards into My Sports → Live & Upcoming. For `guide`, start at the first program in a group with at least 26 channels. Verify focus manually before and after each run.

Each trial holds in one direction then reverses after release. Home and Sports send 12 repeats per direction. Guide sends 24. The first repeat is at 350 ms, then every 60 ms. Compare three trials on the same device with the same content, cache conditions, and preview state. Report frame counts, missed deadlines, and slow frame durations together. A compact viewport draws fewer frames, so counts alone cannot establish smoothness or input latency.

For an idle check, wait until all animations finish on a static page without playing video. Add --idle to the command. The runner takes three five-second samples without sending any keys and flags continuous drawing at 24 fps or more across all samples.

Use --taps to send eight distinct presses 95 ms apart in each direction. Start at the first card for Home and My Sports or the first listing in the guide. The runner matches the injection timestamp to the next frame whose input stage starts afterwards. This is a proxy for response, not a measurement of when the correct pixels reach the TV. A zero is a missing sample, usually because Android retained only the last few frames. Verify the selected title before and after the run and report missing values separately. Wait for search, guide imports, and preview animations to finish before comparing steady-state results.

### Reading burst timings

With `--taps`, each direction starts a new sequence. The first 95 ms is labelled first, the remaining presses through 95 ms after the last press are moving, and subsequent work before the next sequence is settling. Counts use HandleInputStart through FrameCompleted. These exclude wait time before the UI thread handles input and differ from Android's deadline counter. Injection to next frame is a proxy and can include unrelated frames. Discard interrupted runs. Always check the screen, selection and the preview before comparing performance.

On the TV layout, test the first Live & Upcoming game in My Sports. Press right, move down one row and back up. Check that the game and preview return to the same selection. Repeat with channel matching in progress. Use a normal install profile for release comparisons. A forced full compilation on a development device is a separate diagnostic.
