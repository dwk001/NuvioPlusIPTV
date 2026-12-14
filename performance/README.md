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
