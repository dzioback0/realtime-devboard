package com.example.realtimedevboard.execution;

import org.springframework.stereotype.Component;

import java.util.List;

/** Java: javac, then java with a heap limit below the container's memory limit (see README). */
@Component
public class DockerJavaExecutor extends DockerSandboxExecutor {

    public DockerJavaExecutor(ExecutionProperties limits) {
        super(limits);
    }

    @Override
    public Language language() {
        return Language.JAVA;
    }

    @Override
    protected String image() {
        return limits.image();
    }

    @Override
    protected String sourceFile() {
        return "/work/Main.java";
    }

    @Override
    protected List<String> compileCommand() {
        return List.of("javac", "-J-Xmx" + limits.javaHeap(), "-J-XX:-UsePerfData", "-d", "/work", "/work/Main.java");
    }

    @Override
    protected List<String> runCommand() {
        return List.of("java", "-Xmx" + limits.javaHeap(), "-XX:-UsePerfData",
                "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-cp", "/work", "Main");
    }

    @Override
    protected boolean isCompileError(Step compile) {
        return compile.exitCode() == 1 && compile.stderr().contains("Main.java:");
    }

    @Override
    protected boolean isOutOfMemoryError(Step run) {
        return run.exitCode() == 1 && run.stderr().contains("java.lang.OutOfMemoryError");
    }

    @Override
    protected String outOfMemoryMessage() {
        return "Java heap limit (-Xmx" + limits.javaHeap() + ") exceeded: uncaught OutOfMemoryError";
    }
}
