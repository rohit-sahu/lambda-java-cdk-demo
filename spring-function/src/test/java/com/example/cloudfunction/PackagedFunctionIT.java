package com.example.cloudfunction;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PackagedFunctionIT {
    @TempDir Path temp;

    @Test
    void packagedCloudFunctionHandlesHttpApiEvents() throws Exception {
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(Path.of("target", "spring-function.zip")))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                Path target = temp.resolve(entry.getName()).normalize();
                if (!target.startsWith(temp)) {
                    throw new IOException("Invalid ZIP entry: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(zip, target);
                }
            }
        }
        String classpath = Path.of("target", "test-classes").toAbsolutePath() + File.pathSeparator
                + temp + File.pathSeparator + temp.resolve("lib") + "/*";
        Path output = temp.resolve("probe.log");
        ProcessBuilder builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", classpath, FunctionProbe.class.getName()).redirectErrorStream(true).redirectOutput(output.toFile());
        builder.environment().put("MAIN_CLASS", "com.example.cloudfunction.CloudFunctionApplication");
        builder.environment().put("spring_cloud_function_definition", "greet");
        Process process = builder.start();
        if (!process.waitFor(90, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("Cloud Function probe timed out");
        }
        assertEquals(0, process.exitValue(), () -> {
            try {
                return Files.readString(output);
            } catch (IOException e) {
                return e.toString();
            }
        });
    }
}
