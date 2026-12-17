package io.github.seraphina.methodswap.utility;

import com.intellij.ide.plugins.PluginManagerCore;
import com.intellij.ide.plugins.IdeaPluginDescriptor;
import com.intellij.openapi.extensions.PluginId;

import java.io.FileNotFoundException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class AgentFileUtility {
    public static Path getAgentPath() throws FileNotFoundException {
        IdeaPluginDescriptor pluginDescriptor = PluginManagerCore.getPlugin(PluginId.getId("io.github.seraphina.methodswap"));
        if (pluginDescriptor == null) {
            throw new FileNotFoundException("MethodSwap plugin descriptor is unavailable");
        }
        Path agentPath = pluginDescriptor.getPluginPath().resolve("lib").resolve("methodswap-agent-jdk17-1.0.jar");
        if (!Files.isRegularFile(agentPath)) {
            throw new FileNotFoundException("MethodSwap agent jar was not found at " + agentPath);
        }
        return agentPath;
    }
}
