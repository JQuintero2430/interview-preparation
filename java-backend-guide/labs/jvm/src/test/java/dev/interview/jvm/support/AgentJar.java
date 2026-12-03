package dev.interview.jvm.support;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

// Builds, at test time, a -javaagent jar whose only entry is a manifest naming SizeAgent as its Premain-Class. The
// agent class itself is on the child JVM's class path (these test classes), so the jar holds no classes. Created by
// SEC-M08-02; later M08 tasks reuse it (Ex08.2's footprint helper) and do not change it.
public final class AgentJar {

    private AgentJar() {}

    public static Path write(Path directory) throws IOException {
        Manifest manifest = new Manifest();
        Attributes attributes = manifest.getMainAttributes();
        attributes.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        attributes.put(new Attributes.Name("Premain-Class"), SizeAgent.class.getName());
        Path jar = directory.resolve("size-agent.jar");
        try (OutputStream file = Files.newOutputStream(jar);
                JarOutputStream ignored = new JarOutputStream(file, manifest)) {
            // The manifest, written by the constructor, is the whole jar.
        }
        return jar;
    }

    public static String javaagentOption(Path jar) {
        return "-javaagent:" + jar;
    }

    // The JVM calls premain before main and hands over the Instrumentation instance, the only standard API that
    // reports an object's size.
    public static final class SizeAgent {

        private static volatile Instrumentation instrumentation;

        private SizeAgent() {}

        public static void premain(String arguments, Instrumentation instrumentation) {
            SizeAgent.instrumentation = instrumentation;
        }

        // Shallow size: the object itself, not the objects its fields refer to.
        public static long sizeOf(Object object) {
            Instrumentation current = instrumentation;
            if (current == null) {
                throw new IllegalStateException("start the JVM with AgentJar.javaagentOption(AgentJar.write(dir))");
            }
            return current.getObjectSize(object);
        }
    }
}
