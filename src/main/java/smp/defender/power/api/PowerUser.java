package smp.defender.power.api;

/** Somebody who uses power: a train, and later maybe a house or a furnace. Always give the same one, it is counted by it. */
public interface PowerUser {
    /** For people, on the list of the control desk. */
    String name();
}
