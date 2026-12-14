import android.app.Instrumentation;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;

/** Shell-only D-pad workload for the installed Canvas APK. */
public final class CanvasHold {
    public static void main(String[] args) {
        int key = Integer.parseInt(args[0]);
        int repeats = Integer.parseInt(args[1]);
        if (key < KeyEvent.KEYCODE_DPAD_UP || key > KeyEvent.KEYCODE_DPAD_RIGHT ||
                repeats < 1 || repeats > 80) throw new IllegalArgumentException();
        Looper.prepare();
        Instrumentation input = new Instrumentation();
        long start = SystemClock.uptimeMillis();
        if (args.length == 3) {
            int interval = Integer.parseInt(args[2]);
            if (interval < 50 || interval > 500) throw new IllegalArgumentException();
            for (int i = 0; i < repeats; i++) {
                SystemClock.sleep(Math.max(0, start + i * interval - SystemClock.uptimeMillis()));
                long down = SystemClock.uptimeMillis();
                System.out.println("TAP " + System.nanoTime());
                for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
                    input.sendKeySync(new KeyEvent(down, SystemClock.uptimeMillis(), action,
                            key, 0, 0, -1, 0, 0, InputDevice.SOURCE_DPAD));
                }
            }
            return;
        }
        for (int i = 0; i <= repeats + 1; i++) {
            boolean up = i > repeats;
            if (i > 0) {
                long target = start + 350 + (i - 1) * 60L;
                SystemClock.sleep(Math.max(0, target - SystemClock.uptimeMillis()));
            }
            input.sendKeySync(new KeyEvent(start, SystemClock.uptimeMillis(),
                    up ? KeyEvent.ACTION_UP : KeyEvent.ACTION_DOWN, key, up ? 0 : i,
                    0, -1, 0, i == 1 ? KeyEvent.FLAG_LONG_PRESS : 0, InputDevice.SOURCE_DPAD));
        }
    }
}
