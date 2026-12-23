package lab3;

import java.util.concurrent.Executors;

public final class FixedThreadAggregator extends StudentAggregator {
    public FixedThreadAggregator(Kit kit) {
        super(kit, Executors.newFixedThreadPool(kit.intOption("pool", 200)));
    }
}
