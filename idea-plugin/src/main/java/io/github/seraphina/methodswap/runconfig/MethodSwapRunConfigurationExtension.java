package io.github.seraphina.methodswap.runconfig;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.RunConfigurationExtension;
import com.intellij.execution.configurations.JavaParameters;
import com.intellij.execution.configurations.RunConfigurationBase;
import com.intellij.execution.configurations.RunnerSettings;
import io.github.seraphina.methodswap.process.JvmUpdateClient;
import io.github.seraphina.methodswap.utility.AgentFileUtility;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;

public final class MethodSwapRunConfigurationExtension extends RunConfigurationExtension {
    @Override
    public boolean isApplicableFor(@NotNull RunConfigurationBase configuration) {
        return true;
    }

    @Override
    public <T extends RunConfigurationBase<?>> void updateJavaParameters(@NotNull T configuration, @NotNull JavaParameters parameters, @Nullable RunnerSettings runnerSettings) throws ExecutionException {
        try {
            String projectPath = configuration.getProject().getBasePath();
            if (projectPath != null) {
                parameters.getVMParametersList().defineProperty("methodswap.projectPath", projectPath);
            }
            Path agentPath = AgentFileUtility.getAgentPath();
            Path nativeAgentPath = JvmUpdateClient.extractNativeAgent(agentPath);
            if (nativeAgentPath != null) {
                String nativeAgentArgument = "-agentpath:" + nativeAgentPath.toAbsolutePath();
                if (!parameters.getVMParametersList().getParameters().contains(nativeAgentArgument)) {
                    parameters.getVMParametersList().add(nativeAgentArgument);
                }
            }
            String agentArgument = "-javaagent:" + agentPath;
            if (!parameters.getVMParametersList().getParameters().contains(agentArgument)) {
                parameters.getVMParametersList().add(agentArgument);
            }
        } catch (Exception exception) {
            throw new ExecutionException("Unable to locate MethodSwap Java agent", exception);
        }
    }
}
