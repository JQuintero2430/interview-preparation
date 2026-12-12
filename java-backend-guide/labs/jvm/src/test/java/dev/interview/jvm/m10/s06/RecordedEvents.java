package dev.interview.jvm.m10.s06;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordedStackTrace;
import jdk.jfr.consumer.RecordingFile;

// Reads a recording file with the jdk.jfr.consumer API and answers the questions the §6 tests ask of it.
final class RecordedEvents {

    private RecordedEvents() {}

    static List<RecordedEvent> named(Path recording, String eventName) throws IOException {
        return RecordingFile.readAllEvents(recording).stream()
                .filter(event -> event.getEventType().getName().equals(eventName))
                .toList();
    }

    static String threadName(RecordedEvent event, String field) {
        return event.getThread(field).getJavaName();
    }

    // "PricingWork.quote", the simple class name and the method name of the frame.
    static String methodOf(RecordedFrame frame) {
        String type = frame.getMethod().getType().getName();
        return type.substring(type.lastIndexOf('.') + 1) + "."
                + frame.getMethod().getName();
    }

    static String topMethod(RecordedEvent event) {
        RecordedStackTrace stack = event.getStackTrace();
        return stack == null || stack.getFrames().isEmpty()
                ? ""
                : methodOf(stack.getFrames().getFirst());
    }
}
