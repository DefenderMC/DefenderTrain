package smp.defender.train;

/** The numbers of driving on the wire, counted in blocks of driving. All of them are a DRAFT until the owner has tried it and decided. No game code here, so the tests can use it. */
final class Numbers {
    /** How fast a train rolls on its emergency battery when the power is gone, in km/h, until somebody sets it. */
    static final double CRAWL = 40;
    /** The fastest on the battery of a train depot, and how fast a train rolls to the next station when that battery is empty too. In km/h. */
    static final double DEPOT = 40, DEPOT_CRAWL = 20;
    /** How gently it gets slower down to that, and faster when it is slower or stands between two stations. In blocks per second, each second. */
    static final double BATTERY_SLOWS = 1, BATTERY_PULLS = 0.8;
    /** So many ticks without power before it says so. A short gap in the wire is nothing. */
    static final int DARK = 60;
    /** So much has to be in the store before a train without power takes it again. Otherwise it would jerk whenever a little is there. */
    static final double POWER_BACK = 150;
    /** Blocks between two poles. In curves they stand closer by themselves. */
    static final double POLES = 15;

    private Numbers() {}
}
