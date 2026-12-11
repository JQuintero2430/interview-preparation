package dev.interview.jvm.m10.s03;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

// Writes a JAR holding a main class and the classes nested in it, read from the test class path. The AOT cache
// accepts only JAR files on the class path (JEP 483), and the surefire class path is made of directories.
final class AppJar {

    private AppJar() {}

    static Path write(Path jar, Class<?> mainClass) throws IOException {
        try (OutputStream file = Files.newOutputStream(jar);
                JarOutputStream out = new JarOutputStream(file)) {
            for (Class<?> member : mainClass.getNestMembers()) {
                String entry = member.getName().replace('.', '/') + ".class";
                out.putNextEntry(new JarEntry(entry));
                try (InputStream bytes = mainClass.getClassLoader().getResourceAsStream(entry)) {
                    bytes.transferTo(out);
                }
                out.closeEntry();
            }
        }
        return jar;
    }
}
