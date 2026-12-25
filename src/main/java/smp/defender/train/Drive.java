package smp.defender.train;

/** The throttle lever and how the train moves, 20 steps a second. Only maths, so it can be tested without a server. Speed is in blocks per second. */
final class Drive {
    static final double STEP = 0.05, ROLL = 0.5, HARD = 12, BACK = 6;
    static final int MOST = 5, LEAST = -3;

    /** Below zero is backwards. */
    double speed;
    /** 1 to 5 is power, 0 neutral, -1 to -3 brakes. */
    int lever;
    boolean reverse;
    /** The train brakes by itself for a curve, the end of the track or missing land. */
    boolean limited;
    private int up, down;
    private boolean hard;
    /** Keys that were held when the train stopped. Each one counts again after it was let go. */
    private boolean oldW, oldS, wasW, wasS;
    /** How long an old W is held already. */
    private int waited;
    /** The train is parked. Then a held W never starts it, only a new press. */
    boolean held;

    /** The keys, once every step. A tap moves the lever one step, holding moves it on. */
    void keys(boolean w, boolean s, boolean space) {
        wasW = w;
        wasS = s;
        if (!w) { oldW = false; waited = 0; }
        if (!s) oldS = false;
        if (oldW && ++waited > 10 && !held && !s) oldW = false;
        hard = s && space && speed != 0;
        up = w && (!s || oldS) && !oldW ? up + 1 : 0;
        down = s && !w && !oldS ? down + 1 : 0;
        if (hard) { lever = LEAST; reverse = false; return; }
        if (moves(up)) {
            if (reverse) { reverse = false; lever = 0; oldW = true; waited = 0; }
            else lever = Math.min(MOST, lever + 1);
        }
        if (moves(down) && !reverse) {
            if (lever > 0) lever--;
            else if (speed != 0) lever = Math.max(LEAST, lever - 1);
            else if (down == 1) reverse = true;
        }
    }

    private static boolean moves(int held) { return held == 1 || held >= 9 && (held - 9) % 4 == 0; }

    boolean wantsToGo() { return lever > 0 || reverse; }

    /** The driver holds W and nothing happens, because it is still the press from before the stop. */
    boolean ignored() { return oldW && waited > 10; }

    /** Somebody new sits down. Whatever they still hold from walking does not count. */
    void sit() { rest(); oldW = oldS = true; }

    /** Standing still with the lever in neutral. */
    void rest() { speed = 0; lever = 0; reverse = false; limited = false; hard = false; oldW = wasW; oldS = wasS; waited = 0; up = down = 0; }

    /** @return how far to move in this step, forwards is above zero. ahead and behind are the free blocks, cap the highest speed here. */
    double step(boolean driver, double ahead, double behind, double top, double cap) {
        double was = speed;
        if (!driver) { lever = 0; reverse = false; hard = false; slow(5); }
        else if (hard) slow(HARD);
        else if (reverse) { if (speed > 0) slow(5); else speed = Math.max(-Math.min(BACK, top), speed - 1.5 * STEP); }
        else if (lever > 0) {
            double most = top * lever / MOST;
            if (speed < 0) slow(4);
            else if (speed < most) speed = Math.min(most, speed + 0.6 * lever * STEP);
            else speed = Math.max(most, speed - ROLL * STEP);
        } else slow(lever == 0 ? ROLL : -2 * lever);
        if (speed > top) speed = Math.max(top, speed - 6 * STEP);

        return go(was, ahead, behind, cap);
    }

    /** Without power, on the emergency battery: it rolls down to that speed and holds it, also up a slope. Only the brakes work. crawl is that speed, pulls: a slower train gets faster again. */
    double battery(double crawl, boolean pulls, boolean brake, boolean emergency, double ahead, double top, double cap) {
        double was = speed, most = Math.min(top, crawl);
        reverse = false;
        hard = emergency && speed != 0;
        lever = hard ? LEAST : brake ? -2 : 0;
        if (hard) slow(HARD);
        else if (brake) slow(4);
        else if (speed < 0) slow(4);
        else if (speed > most) speed = Math.max(most, speed - Numbers.BATTERY_SLOWS * STEP);
        else if (pulls) speed = Math.min(most, speed + Numbers.BATTERY_PULLS * STEP);
        return go(was, ahead, 1e6, cap);
    }

    /** From driving by itself to a driver: the lever stands where the train drives now. */
    void take(double top) { lever = speed <= 0 ? 0 : Math.clamp(Math.round(speed / top * MOST), 0, MOST); reverse = hard = limited = false; oldW = oldS = false; waited = up = down = 0; }
    /** The other end is the front now. */
    void turned() { speed = -speed; lever = 0; reverse = false; }

    /** Never faster than allowed, and never further than the free track. */
    private double go(double was, double ahead, double behind, double cap) {
        double room = Math.max(0, speed < 0 ? behind : ahead), now = Math.abs(speed), allowed = Math.min(cap, Math.sqrt(2 * Path.GENTLE * room));
        limited = now > allowed;
        // The room can shrink suddenly, for example when land is not loaded in time. Then it brakes hard, not at once.
        if (limited) now = Math.max(allowed, Math.min(now, Math.abs(was)) - HARD * STEP);
        double way = now * STEP;
        if (way >= room - 0.01) { way = room < 0.02 ? 0 : Math.min(way, room); if (room < 0.02) now = 0; }
        way = Math.copySign(way, speed);
        speed = now == 0 ? 0 : Math.copySign(now, speed);
        // Only when it comes to a stop, not in every step while it stands. Otherwise no key would ever count in a curve.
        if (speed == 0 && (was != 0 || wantsToGo())) { boolean l = limited; rest(); limited = l; }
        return way;
    }

    private void slow(double by) {
        double now = Math.max(0, Math.abs(speed) - by * STEP);
        speed = now == 0 ? 0 : Math.copySign(now, speed);
    }

    String text() { return hard ? "EMERGENCY" : reverse ? "REVERSE" : lever > 0 ? "POWER " + lever : lever < 0 ? "BRAKE " + -lever : "NEUTRAL"; }
}
