package io.github.seraphina.methodswap.project;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.startup.StartupActivity;

public final class MethodSwapStartupActivity implements StartupActivity.DumbAware {
    @Override
    public void runActivity(Project project) {
        project.getService(MethodSwapProjectService.class);
    }
}
