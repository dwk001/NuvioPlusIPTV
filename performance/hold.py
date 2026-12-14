"""Measure held D-pad movement while Canvas is foregrounded. Start on a populated row."""
import argparse
import os
import re
from pathlib import Path
import subprocess
import tempfile
import uuid


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial")
    parser.add_argument("route", choices=["home", "guide", "sports"])
    parser.add_argument("--idle", action="store_true",
                        help="Check a settled, static screen instead of injecting keys")
    parser.add_argument("--taps", action="store_true", help="Eight distinct presses, 95 ms apart")
    args = parser.parse_args()
    first, second, count = {"home": (22, 21, 12), "sports": (21, 22, 12),
                            "guide": (20, 19, 24)}[args.route]
    if args.taps:
        first, second, count = (20, 19, 8) if args.route == "guide" else (22, 21, 8)
    sdk = Path(os.environ["ANDROID_HOME"])
    platform = sdk / "platforms/android-35/android.jar"
    d8 = sdk / "build-tools/36.0.0" / ("d8.bat" if os.name == "nt" else "d8")
    adb = ["adb", "-s", args.serial]
    remote = "/data/local/tmp/CanvasHold-" + uuid.uuid4().hex + ".jar"
    package = "com.dwk001.nuvio.canvas"

    def shell(command):
        return subprocess.check_output(adb + ["shell", command], text=True, timeout=45)

    if args.idle:
        # Opt-in for static screens only. A real video or loading indicator should redraw.
        counts = []
        for _ in range(3):
            stats = shell(f"""
                dumpsys window | grep mCurrentFocus | grep -Fq '{package}/' || exit 1
                dumpsys gfxinfo {package} reset >/dev/null
                sleep 5
                dumpsys window | grep mCurrentFocus | grep -Fq '{package}/' || exit 1
                dumpsys gfxinfo {package}
            """)
            match = re.search(r"Total frames rendered: (\d+)", stats)
            if not match:
                raise SystemExit("Frame counters unavailable")
            counts.append(int(match.group(1)))
            print(args.route, "frames in 5 seconds", counts[-1], flush=True)
        if min(counts) >= 120:
            raise SystemExit("Continuous rendering on a static screen. Check for an animation or a layout loop.")
        return

    with tempfile.TemporaryDirectory() as folder:
        out = Path(folder)
        jar = out / "CanvasHold.jar"
        subprocess.run(["javac", "--release", "8", "-cp", platform, "-d", out,
                        Path(__file__).with_name("CanvasHold.java")], check=True)
        subprocess.run([d8, "--lib", platform, "--min-api", "26", "--output", jar,
                        out / "CanvasHold.class"], check=True)
        try:
            subprocess.run(adb + ["push", jar, remote], check=True)
            for trial in range(3):
                stats = shell(f"""
                    dumpsys gfxinfo {package} reset >/dev/null
                    for k in {first} {second}; do
                        dumpsys window | grep mCurrentFocus | grep -Fq '{package}/' || exit 1
                        CLASSPATH={remote} app_process /data/local/tmp CanvasHold $k {count} {"95" if args.taps else ""} || exit 1
                        sleep 0.7
                    done
                    dumpsys gfxinfo {package} framestats
                """)
                print(args.route, trial + 1, flush=True)
                if args.taps:
                    # The first completed frame whose input stage follows injection is
                    # a proxy only. It may contain unrelated animation or several taps.
                    taps = [int(t) for t in re.findall(r"^TAP (\d+)", stats, re.M)]
                    frames = []
                    for section in stats.split("---PROFILEDATA---")[1::2]:
                        lines = section.strip().splitlines()
                        if not lines:
                            continue
                        for line in lines[1:]:
                            row = dict(zip(lines[0].split(","), line.split(",")))
                            if row.get("Flags") == "0" and row.get("HandleInputStart"):
                                frames.append((int(row["HandleInputStart"]), int(row["FrameCompleted"])))
                    gaps = [min((end - t for begin, end in frames if t <= begin <= end < t + 1000000000),
                                default=0) / 1000000 for t in taps]
                    print("Injection to next frame (ms, 0 = missing)", [round(g) for g in gaps])
                    if len(taps) == 2 * count:
                        # Measure all frames, including work after key release. Android
                        # retains a limited history so print sample counts as well.
                        buckets = {"first": [], "moving": [], "settling": []}
                        for begin, end in frames:
                            if begin < taps[0] or end < begin:
                                continue
                            offset = count if begin >= taps[count] else 0
                            phase = ("first" if begin < taps[offset + 1] else
                                     "moving" if begin < taps[offset + count - 1] + 95000000 else "settling")
                            buckets[phase].append((end - begin) / 1000000)
                        for phase, values in buckets.items():
                            print(phase, "frames", len(values), "over 16.7ms", sum(v > 16.7 for v in values),
                                  "max ms", round(max(values, default=0)))
                for line in stats.split("---PROFILEDATA---")[0].splitlines():
                    if line.startswith(("Total frames", "90th percentile", "95th percentile",
                                        "99th percentile", "Number Slow UI", "Number Frame deadline")):
                        print(line, flush=True)
                        if line.startswith("Number Frame deadline"):
                            break
        finally:
            shell("rm -f " + remote)


if __name__ == "__main__":
    main()
