import java.nio.file.Files;
import java.nio.file.Path;

public final class IsolatedClient {
    public static void main(String[] args) throws Exception {
        Class.forName("net.fabricmc.loader.impl.launch.knot.KnotClient")
                .getMethod("main",String[].class).invoke(null,(Object)args);
        // Baritone's cache executors can remain alive after the game has closed.
        String suite=System.getProperty("autostock.check");
        String log=Files.readString(Path.of("check-"+suite+".txt"));
        System.exit(log.contains("ALL PASS") && !log.contains("FAIL ")?0:1);
    }
}
