package com.bencodez.simpleapi.serverhandle;

import java.util.regex.Pattern;

import org.bukkit.entity.Player;

import net.md_5.bungee.api.chat.BaseComponent;

public class CraftBukkitHandle implements IServerHandle {
	/** A newline followed by another one. The server drops the empty line between them, but not a space. */
	private static final Pattern EMPTY_LINE = Pattern.compile("\n(?=(?:\u00a7.)*\n)");

	@Override
	public void sendMessage(Player player, BaseComponent component) {
		player.sendMessage(component.toLegacyText());
	}

	@Override
	public void sendMessage(Player player, BaseComponent... components) {
		// The components form one message. Sent separately, a "\n" between two lines
		// becomes a message of its own and shows as extra blank lines.
		if (components.length == 0) return;
		player.sendMessage(EMPTY_LINE.matcher(BaseComponent.toLegacyText(components)).replaceAll("$0 "));
	}
}
