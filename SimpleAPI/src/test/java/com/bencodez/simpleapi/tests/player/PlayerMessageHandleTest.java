package com.bencodez.simpleapi.tests.player;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.bencodez.simpleapi.player.PlayerUtils;
import com.bencodez.simpleapi.serverhandle.CraftBukkitHandle;
import com.bencodez.simpleapi.serverhandle.SpigotHandle;

import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.TextComponent;

/** A list of lines reaches the player as those lines, with nothing added between them. */
class PlayerMessageHandleTest {
	private static final String SPIGOT_PLAYER = "org.bukkit.entity.Player$Spigot";

	private final Player player = mock(Player.class);

	@Test
	void aServerWithoutSpigotConfigStillUsesTheComponentApi() {
		// Paper 26.4.1 has Player.Spigot but not this class. The test classpath matches it.
		assertThrows(ClassNotFoundException.class, () -> Class.forName("org.spigotmc.SpigotConfig"));
		assertInstanceOf(SpigotHandle.class, PlayerUtils.loadHandle());
	}

	@Test
	void aServerWithoutTheComponentApiUsesTheTextFallback() throws Exception {
		ClassLoader craftBukkit = new WithoutSpigotLoader();
		Object handle = craftBukkit.loadClass(PlayerUtils.class.getName()).getMethod("loadHandle").invoke(null);
		assertEquals(CraftBukkitHandle.class.getName(), handle.getClass().getName());
	}

	@Test
	void theComponentApiGetsTheExactComponentsInOneMessage() {
		Player.Spigot spigot = mock(Player.Spigot.class);
		when(player.spigot()).thenReturn(spigot);
		TextComponent link = new TextComponent("site");
		link.setClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, "https://example.com"));
		BaseComponent[] message = lines(link, new TextComponent("next"));
		new SpigotHandle().sendMessage(player, message);

		ArgumentCaptor<BaseComponent> sent = ArgumentCaptor.forClass(BaseComponent.class);
		verify(spigot).sendMessage(sent.capture(), sent.capture(), sent.capture());
		for (int i = 0; i < message.length; i++) assertSame(message[i], sent.getAllValues().get(i));
		verify(player, never()).sendMessage(anyString());
	}

	@Test
	void theFallbackPutsOneNewlineBetweenLines() {
		assertEquals(List.of("one\ntwo\nthree"),
				fallback(lines(new TextComponent("one"), new TextComponent("two"), new TextComponent("three"))));
	}

	@Test
	void theFallbackKeepsIntentionalBlankLines() {
		// The server drops an empty line inside a message, so it needs a space to stay visible.
		assertEquals(List.of("one\n \ntwo"),
				fallback(lines(new TextComponent("one"), new TextComponent(""), new TextComponent("two"))));
		assertEquals(List.of("one\n \n \ntwo\nthree"),
				fallback(lines(new TextComponent("one\n\n\ntwo"), new TextComponent("three"))));
	}

	@Test
	void theFallbackKeepsColors() {
		TextComponent green = new TextComponent(TextComponent.fromLegacyText("\u00a7aone"));
		TextComponent bold = new TextComponent(TextComponent.fromLegacyText("\u00a7b\u00a7ltwo"));
		new CraftBukkitHandle().sendMessage(player, lines(green, bold));
		verify(player).sendMessage(
				green.toLegacyText() + new TextComponent("\n").toLegacyText() + bold.toLegacyText());
	}

	@Test
	void theFallbackSendsNothingForNoComponents() {
		new CraftBukkitHandle().sendMessage(player, new BaseComponent[0]);
		verifyNoMoreInteractions(player);
	}

	@Test
	void aSingleComponentIsUnchanged() {
		TextComponent message = new TextComponent("one\n\ntwo");
		new CraftBukkitHandle().sendMessage(player, message);
		verify(player).sendMessage(message.toLegacyText());
		verifyNoMoreInteractions(player);
	}

	private List<String> fallback(BaseComponent[] message) {
		new CraftBukkitHandle().sendMessage(player, message);
		ArgumentCaptor<String> sent = ArgumentCaptor.forClass(String.class);
		verify(player, atLeast(1)).sendMessage(sent.capture());
		clearInvocations(player);
		return sent.getAllValues().stream().map(ChatColor::stripColor).toList();
	}

	/** Joins lines the way MessageAPI and AdvancedCore do. */
	private static BaseComponent[] lines(TextComponent... lines) {
		List<BaseComponent> message = new ArrayList<>();
		for (TextComponent line : lines) {
			if (!message.isEmpty()) message.add(new TextComponent("\n"));
			message.add(line);
		}
		return message.toArray(new BaseComponent[0]);
	}

	/** Loads SimpleAPI again on a server API that has no Player.Spigot, such as CraftBukkit. */
	private static final class WithoutSpigotLoader extends ClassLoader {
		WithoutSpigotLoader() {
			super(PlayerUtils.class.getClassLoader());
		}

		@Override
		protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
			if (name.equals(SPIGOT_PLAYER)) throw new ClassNotFoundException(name);
			if (!name.startsWith("com.bencodez.simpleapi.")) return super.loadClass(name, resolve);
			synchronized (getClassLoadingLock(name)) {
				Class<?> loaded = findLoadedClass(name);
				if (loaded != null) return loaded;
				try (InputStream in = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
					if (in == null) throw new ClassNotFoundException(name);
					byte[] code = in.readAllBytes();
					return defineClass(name, code, 0, code.length);
				} catch (java.io.IOException failure) {
					throw new ClassNotFoundException(name, failure);
				}
			}
		}
	}
}
