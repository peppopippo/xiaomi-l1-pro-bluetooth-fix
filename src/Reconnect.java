import java.lang.reflect.*;

/**
 * Runs as the adb shell user via app_process (shell holds BLUETOOTH_PRIVILEGED).
 * Usage: Reconnect <connect|break|status> <bt-address>
 *   connect : allow A2DP for the device (policy 100) and connect it; prints CONNECTED on success, exit 0
 *   break   : disconnect and forbid A2DP (policy 0) -- reproduces the stuck state, for testing only
 *   status  : print policy and state
 */
public class Reconnect {
    static void out(String s) { System.out.println(s); System.out.flush(); }

    public static void main(String[] args) {
        final String mode = args.length > 0 ? args[0] : "status";
        if (args.length < 2) { out("usage: Reconnect <connect|break|status> <bluetooth-address>"); System.exit(64); }
        final String addr = args[1];
        Thread wd = new Thread(() -> { try { Thread.sleep(25000); } catch (Exception e) {} out("TIMEOUT"); System.exit(3); });
        wd.setDaemon(true); wd.start();
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Class<?> looper = Class.forName("android.os.Looper");
            looper.getMethod("prepareMainLooper").invoke(null);
            Object thread = at.getMethod("systemMain").invoke(null);
            Object ctx = at.getMethod("getSystemContext").invoke(thread);
            at.getMethod("initializeMainlineModules").invoke(null);
            Class<?> ba = Class.forName("android.bluetooth.BluetoothAdapter");
            final Object adapter = ba.getMethod("getDefaultAdapter").invoke(null);
            if (adapter == null) { out("NO_ADAPTER"); System.exit(2); }
            int st = (Integer) ba.getMethod("getState").invoke(adapter);
            if (st != 12) { out("BT_NOT_ON state=" + st); System.exit(4); }
            final Object dev = ba.getMethod("getRemoteDevice", String.class).invoke(adapter, addr);
            final Class<?> devC = Class.forName("android.bluetooth.BluetoothDevice");
            Class<?> listenerC = Class.forName("android.bluetooth.BluetoothProfile$ServiceListener");
            Object listener = Proxy.newProxyInstance(Reconnect.class.getClassLoader(), new Class<?>[]{listenerC}, (p, m, a) -> {
                if (m.getName().equals("onServiceConnected")) {
                    int code = 1;
                    try { code = run(mode, a[1], devC, dev); }
                    catch (Throwable t) { Throwable c = t instanceof InvocationTargetException ? t.getCause() : t; out("ERR " + c); }
                    System.exit(code);
                }
                return null;
            });
            Object ok = ba.getMethod("getProfileProxy", Class.forName("android.content.Context"), listenerC, int.class).invoke(adapter, ctx, listener, 2);
            if (!Boolean.TRUE.equals(ok)) { out("NO_PROXY"); System.exit(5); }
            looper.getMethod("loop").invoke(null);
        } catch (Throwable t) {
            Throwable c = t instanceof InvocationTargetException ? t.getCause() : t;
            out("ERR " + c);
            System.exit(1);
        }
    }

    static int run(String mode, Object prof, Class<?> devC, Object dev) throws Exception {
        Class<?> pc = prof.getClass();
        Method getPolicy = pc.getMethod("getConnectionPolicy", devC);
        Method setPolicy = pc.getMethod("setConnectionPolicy", devC, int.class);
        Method getState = pc.getMethod("getConnectionState", devC);
        int policy = (Integer) getPolicy.invoke(prof, dev);
        int state = (Integer) getState.invoke(prof, dev);
        if (mode.equals("status")) { out("policy=" + policy + " state=" + state); return 0; }
        if (mode.equals("break")) {
            pc.getMethod("disconnect", devC).invoke(prof, dev);
            Thread.sleep(1500);
            setPolicy.invoke(prof, dev, 0);
            out("BROKEN policy=" + getPolicy.invoke(prof, dev) + " state=" + getState.invoke(prof, dev));
            return 0;
        }
        if (state == 2) { out("CONNECTED already policy=" + policy); return 0; }
        if (policy != 100) { out("policy " + policy + " -> 100: " + setPolicy.invoke(prof, dev, 100)); }
        out("connect: " + pc.getMethod("connect", devC).invoke(prof, dev));
        for (int i = 0; i < 20; i++) {
            Thread.sleep(500);
            if ((Integer) getState.invoke(prof, dev) == 2) { out("CONNECTED after " + ((i + 1) * 500) + "ms"); return 0; }
        }
        out("NOT_CONNECTED");
        return 1;
    }
}
