package smp.defender.power.api;

/** A power station, seen by those who use its power. Only good until the next joined(). */
public interface PowerSource {
    /** Is it on, with something stored? */
    boolean live();
    double stored();
    /** Takes power out of the store. @return how much there really was */
    double take(PowerUser user, double much);

    // ---- since 3.2. Ask whether these exist before you use them, an older version does not have them.

    /** Is this a train depot? When it has no power left, trains roll slowly to the next station. */
    default boolean depot() { return false; }
    /** Does the power come from the battery of a depot now? Then trains go on, but slowly. */
    default boolean battery() { return false; }
    /** Why there is no power, for people, or null when the source does not know it better. Begins small and without a dot. */
    default String why() { return null; }
}
