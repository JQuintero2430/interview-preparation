package dev.interview.concurrency.m12.s08;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.testsupport.ChildJvm;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class HashMapRaceTest {

    private static final int KEYS = 40_000;
    private static final Pattern PERMITTED = Pattern.compile(
            "outcome=(?:complete size=(?<size>\\d+) found=(?<found>\\d+)|exception type=\\S+|unfinished)");

    @Test
    @DisplayName("M12 §8 · concurrent puts into a HashMap end in one of the permitted outcomes")
    void hashMapEndsInAPermittedOutcome() throws Exception {
        String outcome = runProbe("hashmap");

        // Permitted: every key present, some lost, an exception, or not finished within the bound. Which one happens
        // is not asserted: the program has a data race, so no single result is promised.
        Matcher matcher = PERMITTED.matcher(outcome);
        assertThat(matcher.matches()).as(outcome).isTrue();
        if (matcher.group("size") != null) {
            assertThat(Integer.parseInt(matcher.group("size"))).isBetween(0, KEYS);
            assertThat(Integer.parseInt(matcher.group("found"))).isBetween(0, KEYS);
        }
    }

    @Test
    @DisplayName("M12 §8 · the same concurrent puts into a ConcurrentHashMap always keep every key")
    void concurrentHashMapKeepsEveryKey() throws Exception {
        assertThat(runProbe("concurrent")).isEqualTo("outcome=complete size=40000 found=40000");
    }

    private static String runProbe(String kind) throws Exception {
        ChildJvm.Result result = ChildJvm.run(HashMapRaceProbe.class.getName(), List.of(), List.of(kind));
        assertThat(result.exitCode()).as(String.join("\n", result.lines())).isZero();
        return result.lines().getLast();
    }
}
