package dev.valeria.vcchello;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.plugin.java.JavaPlugin;

/** Test plugin for the VCC workbench: proves a build loads, registers a command and logs cleanly. */
public final class VccHello extends JavaPlugin {
    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(new JoinListener(), this);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                event.registrar().register("vcchello", "Replies with the VCC test plugin status", new HelloCommand(this)));
        getLogger().info("VccHello " + getPluginMeta().getVersion() + " enabled on " + getServer().getMinecraftVersion());
    }

    @Override
    public void onDisable() {
        getLogger().info("VccHello disabled");
    }

    private record HelloCommand(VccHello plugin) implements BasicCommand {
        @Override
        public void execute(CommandSourceStack source, String[] args) {
            String msg = "VCC hello works: plugin " + plugin.getPluginMeta().getVersion()
                    + ", " + plugin.getServer().getOnlinePlayers().size() + " online";
            source.getSender().sendMessage(Component.text(msg, NamedTextColor.GREEN));
            plugin.getLogger().info("vcchello ran by " + source.getSender().getName());
        }
    }
}
