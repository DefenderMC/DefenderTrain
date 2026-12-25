package smp.defender.power.api;

/** A power station, seen by those who use its power. Only good until the next joined(). */
public interface PowerSource {
    /** Is it on, with something stored? */
    boolean live();
    double stored();
    /** Takes power out of the store. @return how much there really was */
    double take(PowerUser user, double much);
}
