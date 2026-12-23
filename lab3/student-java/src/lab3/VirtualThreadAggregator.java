package lab3;

import java.util.concurrent.Executors;

public final class VirtualThreadAggregator extends StudentAggregator {
    public VirtualThreadAggregator(Kit kit) {
        super(kit, Executors.newVirtualThreadPerTaskExecutor());
    }
}
