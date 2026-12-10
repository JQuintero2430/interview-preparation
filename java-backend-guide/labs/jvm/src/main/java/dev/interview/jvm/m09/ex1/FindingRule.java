package dev.interview.jvm.m09.ex1;

import java.util.Optional;

// Strategy: each rule looks at one pause and either reports it or not. Adding a rule is adding a constant.
public enum FindingRule {
    HUMONGOUS_ALLOCATION {
        @Override
        Optional<String> detail(Pause pause) {
            return Optional.of(pause.cause()).filter("G1 Humongous Allocation"::equals);
        }
    },
    EVACUATION_FAILURE {
        @Override
        Optional<String> detail(Pause pause) {
            return pause.evacuationFailure();
        }
    },
    FULL_COLLECTION {
        @Override
        Optional<String> detail(Pause pause) {
            return Optional.of(pause.cause()).filter(cause -> pause.kind() == PauseKind.FULL);
        }
    };

    abstract Optional<String> detail(Pause pause);

    Optional<Finding> check(Pause pause) {
        return detail(pause).map(detail -> new Finding(this, pause.gcId(), detail));
    }
}
