package smp.defender.train;

import java.util.ArrayList;
import java.util.List;

/**
 * Which blocks of the parked train are solid. Only maths, so it can be tested without a server.
 * The train is a nose of 20 blocks, a gap of 1, a middle car of 20, a gap and a nose the other way round.
 * t is how many blocks from the front tip (0 to 61), side is -3 to 3 with right above zero, up 0 is the floor, one block over the ground.
 * The numbers are the same as in scripts/train/arrow_car.py in DefenderPack.
 */
final class Shape {
    static final int CAR = 20, LONG = 62, HALF = 31;
    /** The first of the two blocks of each door. */
    static final int[] DOORS = {10, 30, 50};
    /** The floor over the top of the rails. */
    static final double FLOOR = 1.144;
    private static final double[][] LINE = {{0, .83}, {.12, 1.27}, {2, 2.0}, {4.6, 2.86}, {7.6, 4.45}, {8.9, 4.744}, {20, 4.744}};

    record Cell(int t, int side, int up) {
        boolean step() { return up < 0; }
        boolean door() { return Shape.door(t, side, up); }
    }

    private Shape() {}

    static double top(double z) {
        for (int i = 1; i < LINE.length; i++) if (z <= LINE[i][0]) return LINE[i - 1][1] + (LINE[i][1] - LINE[i - 1][1]) * (z - LINE[i - 1][0]) / (LINE[i][0] - LINE[i - 1][0]);
        return LINE[LINE.length - 1][1];
    }

    static double half(double z) { return 0.95 + 1.55 * Math.pow(Math.min(1, z / 8.9), 0.8); }

    static boolean door(int t, int side, int up) {
        if (Math.abs(side) != 2 || up < 1 || up > 3) return false;
        for (int d : DOORS) if (t == d || t == d + 1) return true;
        return false;
    }

    /** Air that people can stand in. */
    static boolean inside(int t, int side, int up) {
        if (t < 7 || t > LONG - 8 || up < 1) return false;
        boolean passage = t >= 19 && t <= 21 || t >= 40 && t <= 42;
        return passage ? side == 0 && up <= 2 : Math.abs(side) <= 1 && up <= 3;
    }

    /** Next to the seats at the windows. People's heads are in there, and inside a solid block they would see nothing and get hurt. */
    static boolean window(int t, int side, int up) {
        if (Math.abs(side) != 2 || up != 2) return false;
        int k = t < CAR ? t : t >= LONG - CAR ? LONG - 1 - t : t - CAR - 1;
        return t > CAR && t < LONG - CAR - 1 ? k >= 1 && k <= 7 || k >= 12 && k <= 18 : k >= 13 && k <= 18;
    }

    private static boolean solid(int t, int side, int up) {
        if (inside(t, side, up) || window(t, side, up)) return false;
        if (t == CAR || t == LONG - CAR - 1) return Math.abs(side) <= 1 && up <= 3;
        int k = Math.min(t, LONG - 1 - t);
        return k >= 7 || Math.abs(side) <= Math.floor(half(k + 0.5) + 0.5) && top(k + 0.5) >= FLOOR - 1 + up + 0.5;
    }

    /** Every solid block with closed doors, and the steps under the doors. */
    static List<Cell> cells() {
        List<Cell> all = new ArrayList<>();
        for (int t = 0; t < LONG; t++) for (int side = -2; side <= 2; side++) for (int up = 0; up <= 4; up++) if (solid(t, side, up)) all.add(new Cell(t, side, up));
        for (int d : DOORS) for (int t = d; t <= d + 1; t++) { all.add(new Cell(t, -3, -1)); all.add(new Cell(t, 3, -1)); }
        return all;
    }
}
