package io.github.seraphina.methodswap.runconfig;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.RunConfigurationExtension;
import com.intellij.execution.configurations.JavaParameters;
import com.intellij.execution.configurations.RunConfigurationBase;
import com.intellij.execution.configurations.RunnerSettings;
import io.github.seraphina.methodswap.jdk17.Java17Agent;
import io.github.seraphina.methodswap.project.MethodSwapProjectService;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;

public final class MethodSwapRunConfigurationExtension extends RunConfigurationExtension {
    @Override
    public boolean isApplicableFor(@NotNull RunConfigurationBase configuration) {
        return true;
    }

    @Override
    public <T extends RunConfigurationBase<?>> void updateJavaParameters(@NotNull T configuration, @NotNull JavaParameters parameters, @Nullable RunnerSettings runnerSettings) throws ExecutionException {
        try {
            configuration.putUserData(MethodSwapProjectService.METHODSWAP_RUN_CONFIGURATION, true);
            configuration.getProject().getService(MethodSwapProjectService.class);
            File agentFile = new File(Java17Agent.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            String agentArgument = "-javaagent:" + agentFile.getAbsolutePath();
            if (!parameters.getVMParametersList().getParameters().contains(agentArgument)) {
                parameters.getVMParametersList().add(agentArgument);
            }
        } catch (Exception exception) {
            throw new ExecutionException("Unable to locate MethodSwap Java agent", exception);
        }
    }
}
