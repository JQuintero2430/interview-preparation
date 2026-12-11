package dev.interview.jvm.m10.s04;

import java.nio.file.Path;
import org.openjdk.jmh.runner.options.ChainedOptionsBuilder;
import org.openjdk.jmh.runner.options.OptionsBuilder;
import org.openjdk.jmh.runner.options.TimeValue;

// Short JMH settings for tests (M10 plan §1, route R7): enough iterations for JMH to compute an error, short enough
// for a build. Real measurements keep JMH's defaults (5 forks, 5 warm-up and 5 measurement iterations of 10 s).
final class ShortRuns {

    private static final TimeValue ITERATION_TIME = TimeValue.milliseconds(300);

    private ShortRuns() {}

    static ChainedOptionsBuilder of(Class<?> benchmark, Path workDir) {
        return of(benchmark.getName() + "\\.", workDir);
    }

    // includeRegex is matched against "<class name>.<method name>", as JMH's -include option is.
    static ChainedOptionsBuilder of(String includeRegex, Path workDir) {
        return new OptionsBuilder()
                .include(includeRegex)
                .forks(1)
                .warmupIterations(2)
                .warmupTime(ITERATION_TIME)
                .measurementIterations(3)
                .measurementTime(ITERATION_TIME)
                .shouldFailOnError(true)
                .output(workDir.resolve("jmh.log").toString()); // keeps JMH's report out of the build log
    }
}
