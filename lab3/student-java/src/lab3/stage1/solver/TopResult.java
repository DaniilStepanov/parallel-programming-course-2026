package lab3.stage1.solver;

interface TopResult {

    void offer(
            int flightId1,
            int flightId2,
            int flightId3,
            int price,
            int travelMinutes
    );

    int worstPrice();
}