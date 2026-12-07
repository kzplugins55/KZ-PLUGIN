package dev.kaizen.kztier;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.Map;

public final class MessageService {
    private final FileConfiguration config;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();

    public MessageService(FileConfiguration config) {
        this.config = config;
    }

    public void send(CommandSender sender, String key) {
        send(sender, key, Map.of());
    }

    public void send(CommandSender sender, String key, Map<String, String> placeholders) {
        String prefix = config.getString("prefix", "");
        String message = config.getString("messages." + key);
        if (message == null) {
            throw new IllegalArgumentException("Missing configured message: " + key);
        }
        String rendered = prefix + message;
        for (Map.Entry<String, String> entry : placeholders.entrySet()) {
            rendered = rendered.replace("<" + entry.getKey() + ">", entry.getValue());
        }
        sender.sendMessage(miniMessage.deserialize(rendered));
    }

    public void sendPrefixed(CommandSender sender, String message) {
        sender.sendMessage(miniMessage.deserialize(config.getString("prefix", "") + message));
    }

    public Component component(String text) {
        return miniMessage.deserialize(text);
    }
}
