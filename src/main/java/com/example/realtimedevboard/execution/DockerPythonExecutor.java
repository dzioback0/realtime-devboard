package com.example.realtimedevboard.execution;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Python tame pačiame sandbox'e kaip Java: tos pačios ribos, read-only šaknis, be tinklo, nobody, be capabilities, o
 * /work lieka noexec (interpretatorius skaito main.py, iš /work niekas nevykdoma). „Kompiliavimo“ žingsnis tik
 * išanalizuoja kodą, todėl sintaksės klaida yra COMPILATION_ERROR dar prieš ką nors paleidžiant.
 */
@Component
public class DockerPythonExecutor extends DockerSandboxExecutor {

    private static final Pattern SYNTAX_ERROR = Pattern.compile("\\b(SyntaxError|IndentationError|TabError)\\b");
    /** Išanalizuoja nepaleisdamas ir nerašydamas .pyc failų (šaknies failų sistema ir taip read-only). */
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

    /** -I: izoliuotas režimas (nepaiso PYTHON* kintamųjų ir naudotojo site-packages), -B: be .pyc, -u: išvestis be buferio. */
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
