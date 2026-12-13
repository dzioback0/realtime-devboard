package com.example.realtimedevboard.execution;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Python in the same sandbox as Java: same limits, read-only root, no network, nobody, no capabilities, and
 * /work stays noexec (the interpreter reads main.py, nothing in /work is executed). The "compile" step only
 * parses the code, so a syntax error is a COMPILATION_ERROR before anything runs.
 */
@Component
public class DockerPythonExecutor extends DockerSandboxExecutor {

    private static final Pattern SYNTAX_ERROR = Pattern.compile("\\b(SyntaxError|IndentationError|TabError)\\b");
    /** Parses without running and without writing .pyc files (the root file system is read-only anyway). */
    private static final String SYNTAX_CHECK =
            "import ast; ast.parse(open('/work/main.py', encoding='utf-8').read(), '/work/main.py')";

    private final String image;

    public DockerPythonExecutor(ExecutionProperties limits,
                                @Value("${devboard.execution.python-image:python:3.13-slim}") String image) {
        super(limits);
        this.image = image;
    }

    @Override
    public Language language() {
        return Language.PYTHON;
    }

    @Override
    protected String image() {
        return image;
    }

    @Override
    protected String sourceFile() {
        return "/work/main.py";
    }

    @Override
    protected List<String> compileCommand() {
        return List.of("python3", "-I", "-B", "-c", SYNTAX_CHECK);
    }

    /** -I: isolated (ignores PYTHON* variables and user site-packages), -B: no .pyc, -u: output not buffered. */
    @Override
    protected List<String> runCommand() {
        return List.of("python3", "-I", "-B", "-u", "/work/main.py");
    }

    @Override
    protected boolean isCompileError(Step compile) {
        return compile.exitCode() == 1 && SYNTAX_ERROR.matcher(compile.stderr()).find();
    }

    @Override
    protected boolean isOutOfMemoryError(Step run) {
        return run.exitCode() == 1 && run.stderr().contains("MemoryError");
    }

    @Override
    protected String outOfMemoryMessage() {
        return "Python ran out of memory (container limit " + limits.memory() + "): MemoryError";
    }
}
