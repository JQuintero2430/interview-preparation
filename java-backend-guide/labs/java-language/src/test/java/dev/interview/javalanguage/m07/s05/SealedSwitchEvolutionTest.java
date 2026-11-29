package dev.interview.javalanguage.m07.s05;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.javalanguage.m01.support.InMemoryCompiler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Separate compilation: a client compiled against v1 of a sealed hierarchy runs against v2, which permits one more
// record. The JVM does not re-check the client's switches (JLS 25 §13.4.2.1), so the synthetic default decides.
class SealedSwitchEvolutionTest {

    private static final String SHAPE_V1 = "public sealed interface Shape permits Circle, Square {}";
    private static final String SHAPE_V2 = "public sealed interface Shape permits Circle, Square, Triangle {}";
    private static final String CIRCLE = "public record Circle(double r) implements Shape {}";
    private static final String SQUARE = "public record Square(double side) implements Shape {}";
    private static final String TRIANGLE = "public record Triangle(double base, double height) implements Shape {}";

    private static final String CLIENT = """
            public class Client {
                public static String exhaustive(Shape shape) {
                    return switch (shape) {
                        case Circle c -> "circle";
                        case Square s -> "square";
                    };
                }

                public static String withDefault(Shape shape) {
                    return switch (shape) {
                        case Circle c -> "circle";
                        case Square s -> "square";
                        default -> "unknown";
                    };
                }
            }
            """;

    private static Class<?> clientRunningAgainstShapeV2() throws ClassNotFoundException {
        var original = InMemoryCompiler.compile(
                Map.of("Shape", SHAPE_V1, "Circle", CIRCLE, "Square", SQUARE, "Client", CLIENT), "--release", "25");
        var library = InMemoryCompiler.compile(
                Map.of("Shape", SHAPE_V2, "Circle", CIRCLE, "Square", SQUARE, "Triangle", TRIANGLE), "--release", "25");
        assertThat(original.success()).isTrue();
        assertThat(library.success()).isTrue();

        Map<String, byte[]> deployed = new HashMap<>(library.classes());
        deployed.put("Client", original.classes().get("Client"));
        return new InMemoryCompiler.Result(true, List.of(), Map.copyOf(deployed)).load("Client");
    }

    private static Object call(Class<?> client, String method, Object shape) throws ReflectiveOperationException {
        Class<?> shapeType = client.getClassLoader().loadClass("Shape");
        Method target = client.getMethod(method, shapeType);
        return target.invoke(null, shape);
    }

    private static Object newShape(Class<?> client, String type, Object... args) throws ReflectiveOperationException {
        Class<?> record = client.getClassLoader().loadClass(type);
        return record.getDeclaredConstructors()[0].newInstance(args);
    }

    @Test
    @DisplayName("M07 §5 · a sealed subtype added after compilation makes the switch throw MatchException")
    void newPermittedSubtype_throwsMatchException() throws ReflectiveOperationException {
        Class<?> client = clientRunningAgainstShapeV2();

        assertThat(call(client, "exhaustive", newShape(client, "Circle", 1.0))).isEqualTo("circle");
        assertThatThrownBy(() -> call(client, "exhaustive", newShape(client, "Triangle", 1.0, 2.0)))
                .isInstanceOf(InvocationTargetException.class)
                .cause()
                .isExactlyInstanceOf(MatchException.class);
    }

    @Test
    @DisplayName("M07 §5 · with a default, the new subtype is silently routed to it")
    void newPermittedSubtype_withDefaultIsSilent() throws ReflectiveOperationException {
        Class<?> client = clientRunningAgainstShapeV2();

        assertThat(call(client, "withDefault", newShape(client, "Triangle", 1.0, 2.0)))
                .isEqualTo("unknown");
    }

    @Test
    @DisplayName("M07 §5 · recompiling the client against v2 turns the gap into compiler.err.not.exhaustive")
    void recompiledClient_reportsTheGap() {
        var recompiled = InMemoryCompiler.compile(
                Map.of("Shape", SHAPE_V2, "Circle", CIRCLE, "Square", SQUARE, "Triangle", TRIANGLE, "Client", CLIENT),
                "--release",
                "25");

        assertThat(recompiled.errorCodes()).containsExactly("compiler.err.not.exhaustive");
    }
}
