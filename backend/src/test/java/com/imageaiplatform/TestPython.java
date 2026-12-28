package com.imageaiplatform;

import java.nio.file.Path;

public final class TestPython {
    private TestPython() {}

    public static String executable() {
        return System.getProperty("os.name").startsWith("Windows")
                ? Path.of(System.getProperty("user.home"), "anaconda3", "envs", "img-ai-py311", "python.exe").toString()
                : "python3";
    }
}
