package lab3.stage1.solver;

/**
 * Sink that collects candidate routes found by {@link RouteSearch}: a bounded top-K plus an accessor for the
 * current worst price so the search can prune. Implemented by the sequential solver's fixed top-K and by each
 * ForkJoin leaf's local top-K.
 */
interface TopResult {

    /** Consider adding a route; the implementation keeps only the best {@code K} seen so far. */
    void offer(
            int flightId1,
            int flightId2,
            int flightId3,
            int price,
            int travelMinutes
    );

    /** Price of the worst route currently kept, or {@code Integer.MAX_VALUE} while fewer than K are held. */
    int worstPrice();
}