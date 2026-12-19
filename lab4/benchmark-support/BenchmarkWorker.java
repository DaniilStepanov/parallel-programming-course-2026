import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/** Runs successive independent assignments in a single warmed-up JVM. */
public final class BenchmarkWorker {
    public static void main(String[] args) throws Exception {
        var input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        System.out.println("READY");

        String line;
        while ((line = input.readLine()) != null) {
            String[] workerArgs = line.split(" ");
            long start = System.nanoTime();
            Main.main(workerArgs);
            long elapsed = System.nanoTime() - start;
            System.out.println("DONE " + elapsed);
        }
    }
}
