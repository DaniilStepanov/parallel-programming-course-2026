package lab2;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Random;

/* Стратегии выбора следующего потока.
 * FirstAlive — этап 1, Replay — этап 2, RandomPick — этап 3, Dfs — этап 4 (ограничение bound — этап 5).
 * enabled — номера потоков, которые могут сделать шаг, по возрастанию; last — прошлый выбранный (-1 в начале). */
public final class Strategies {
    private Strategies() { }

    /** Всегда первый поток из enabled. */
    public static final class FirstAlive implements Strategy {
        public int pick(List<Integer> enabled, int last) {
            return enabled.getFirst();
        }
    }

    /** Проигрывает трассу: на i-м решении выбирает поток trace[i] ('A' -> 0, 'B' -> 1). */
    public static final class Replay implements Strategy {
        private volatile int stepNum = 0;
        private final String trace;

        public Replay(String trace) {
            this.trace = trace;
        }

        /** Сбросить позицию в трассе перед прогоном. */
        public void beginRun() {
            stepNum = 0;
        }

        public int pick(List<Integer> enabled, int last) {
            if (stepNum >= trace.length()) {
                throw new IllegalArgumentException("Cannot pick thread in step %d, because it wasn't have restricted step count".formatted(stepNum));
            }
            int currentThreadNum = trace.charAt(stepNum);
            if (!enabled.contains(currentThreadNum)) {
                throw new IllegalArgumentException(
                        "Cannot pick thread %s, because it wasn't contains in enabled: %s".formatted((char) currentThreadNum,
                                                                                                     enabled));
            }
            stepNum++;
            return currentThreadNum;
        }
    }

    /** Случайный поток: enabled.get(rnd.nextInt(enabled.size())), rnd = new java.util.Random(seed). */
    public static final class RandomPick implements Strategy {
        private final Random rnd;

        public RandomPick(long seed) {
            rnd = new Random(seed);
        }

        public int pick(List<Integer> enabled, int last) {
            return enabled.get(rnd.nextInt(enabled.size()));
        }
    }

    /** Stateless DFS по дереву выборов: каждый прогон с нуля, повторяет префикс прошлого и берёт следующий вариант.
     *  bound — максимум вытеснений (этап 5); для dfs runner передаёт Integer.MAX_VALUE. */
    public static final class Dfs implements Strategy {
        private int depth = 0;
        private int levelBranchCount = 0;
        private int exclusionCount = 0;
        private final int bound;
        private final List<Branch> tree = new ArrayList<>();

        public Dfs(int bound) {this.bound = bound;}

        /** Подготовиться к новому прогону (позиция в пути, счётчик вытеснений). */
        public void beginRun() {
            depth = 0;
            exclusionCount = 0;
        }

        public int pick(List<Integer> enabled, int last) {
            var enabledWithExclusionRestrictions = enabled.stream()
                                                          .filter(threadNum -> {
                                                              boolean isExclusion =
                                                                      last != -1
                                                                              && threadNum != last
                                                                              && enabled.contains(last);

                                                              return !isExclusion || exclusionCount < bound;
                                                          })
                                                          .toList();
            Branch branch;
            if (depth < tree.size()) {
                branch = tree.get(depth);
                if (!Objects.equals(branch.enabledOptions, enabledWithExclusionRestrictions)) {
                    throw new IllegalStateException(
                            "Wrong enabled in pick, cannot match options from branch: %s with enabled threads %s".formatted(branch.enabledOptions,
                                                                                                                            enabled));
                }
            } else {
                branch = new Branch(List.copyOf(enabledWithExclusionRestrictions), 0);
                tree.add(branch);
            }
            depth++;
            Integer pickedThread = branch.enabledOptions.get(branch.selectedIndex);
            if (pickedThread != last && last != -1 && enabled.contains(last)) {
                exclusionCount++;
            }
            return pickedThread;
        }

        /** Выбрать следующий путь; false — дерево обойдено. */
        public boolean endRun() {
            while (tree.size() > depth) {
                tree.removeLast();
            }
            for (int i = tree.size() - 1; i >= 0; i--) {
                Branch branch = tree.get(i);
                int nextIndex = branch.selectedIndex + 1;
                if (nextIndex < branch.enabledOptions.size()) {
                    tree.set(i, new Branch(branch.enabledOptions, nextIndex));
                    while (tree.size() > i + 1) {
                        tree.removeLast();
                    }
                    return true;
                }
            }
            return false;
        }
    }

    private record Branch(List<Integer> enabledOptions, int selectedIndex) {}
}
