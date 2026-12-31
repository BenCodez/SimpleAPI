package com.bencodez.simpleapi.player;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import com.bencodez.simpleapi.serverhandle.CraftBukkitHandle;
import com.bencodez.simpleapi.serverhandle.IServerHandle;
import com.bencodez.simpleapi.serverhandle.SpigotHandle;
import com.google.common.collect.Iterables;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import lombok.Getter;
import net.md_5.bungee.api.chat.BaseComponent;

public class PlayerUtils {
	@Getter
	private static IServerHandle serverHandle = loadHandle();

	private static final BlockFace[] axis = { BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST };

	private static final BlockFace[] radial = { BlockFace.NORTH, BlockFace.NORTH_EAST, BlockFace.EAST,
			BlockFace.SOUTH_EAST, BlockFace.SOUTH, BlockFace.SOUTH_WEST, BlockFace.WEST, BlockFace.NORTH_WEST };

	public static boolean canBreakBlock(Player p, Block b) {
		BlockBreakEvent block = new BlockBreakEvent(b, p);
		Bukkit.getPluginManager().callEvent(block);
		if (!block.isCancelled()) {
			return true;
		}
		return false;
	}

	public static boolean canInteract(Player p, Block clickedBlock, Action action, ItemStack item,
			BlockFace clickedFace) {
		PlayerInteractEvent event = new PlayerInteractEvent(p, action, item, clickedBlock, clickedFace);
		Bukkit.getPluginManager().callEvent(event);
		if (event.useItemInHand().equals(Event.Result.DENY)) {
			return false;
		}
		return true;
	}

	/**
	 * Fetches UUID from Mojang API.
	 *
	 * @param playerName player name
	 * @return UUID or null if not found
	 * @throws Exception if request fails
	 */
	public static UUID fetchUUID(String playerName) throws Exception {
		HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

		HttpRequest request = HttpRequest.newBuilder()
				.uri(URI.create("https://api.mojang.com/users/profiles/minecraft/" + playerName)).GET()
				.timeout(Duration.ofSeconds(5)).build();

		HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

		if (response.statusCode() == 400 || response.statusCode() == 404) {
			return null;
		}

		if (response.statusCode() < 200 || response.statusCode() >= 300) {
			throw new IOException("HTTP " + response.statusCode());
		}

		JsonElement element = JsonParser.parseString(response.body());
		JsonObject object = element.getAsJsonObject();
		String uuidAsString = object.get("id").getAsString();

		return parseUUIDFromString(uuidAsString);
	}

	/**
	 * Gets the player meta.
	 *
	 * @param player the player
	 * @param str    the str
	 * @return the player meta
	 */
	public static Object getPlayerMeta(JavaPlugin plugin, Player player, String str) {
		for (MetadataValue meta : player.getMetadata(str)) {
			if (meta.getOwningPlugin().equals(plugin)) {
				return meta.value();
			}
		}
		return null;
	}

	public static Player getRandomOnlinePlayer() {
		for (Player player : Bukkit.getOnlinePlayers()) {
			return player;
		}

		return null;
	}

	public static Player getRandomPlayer() {
		return Iterables.getFirst(Bukkit.getOnlinePlayers(), null);
	}

	public static Inventory getTopInventory(Player player) {
		InventoryView oInv = player.getOpenInventory();
		if (oInv == null) {
			return null;
		}
		Method method;
		try {
			method = InventoryView.class.getDeclaredMethod("getTopInventory");
			return (Inventory) method.invoke(oInv);
		} catch (NoSuchMethodException | SecurityException | IllegalAccessException | IllegalArgumentException
				| InvocationTargetException e) {
			e.printStackTrace();
		}
		return oInv.getTopInventory();
	}

	public static boolean hasEitherPermission(CommandSender sender, String perm) {
		if (!(sender instanceof Player) || perm.equals("")) {
			return true;
		}

		boolean hasPerm = false;

		for (String permission : perm.split("\\|")) {
			if (sender.hasPermission(permission)) {
				hasPerm = true;
			}
		}

		return hasPerm;
	}

	/**
	 * Checks if is player.
	 *
	 * @param sender the sender
	 * @return true, if is player
	 */
	public static boolean isPlayer(CommandSender sender) {
		if (sender instanceof Player) {
			return true;
		}
		return false;
	}

	/**
	 * Checks if is player online.
	 *
	 * @param playerName the player name
	 * @return true, if is player online
	 */
	public static boolean isPlayerOnline(String playerName) {
		if (playerName == null) {
			return false;
		}
		Player player = Bukkit.getPlayerExact(playerName);
		if (player != null) {
			return true;
		}
		return false;
	}

	public static IServerHandle loadHandle() {
		try {
			// Look for the method SpigotHandle calls. Paper 26.4 has it, but no longer has
			// org.spigotmc.SpigotConfig.
			Class.forName("org.bukkit.entity.Player$Spigot").getMethod("sendMessage", BaseComponent[].class);
			return new SpigotHandle();
		} catch (ReflectiveOperationException | LinkageError ex) {
			return serverHandle = new CraftBukkitHandle();
		}
	}

	/**
	 * Gets the nearest player to the given location within the specified max
	 * distance.
	 *
	 * @param location    The center location to search from.
	 * @param maxDistance The maximum distance (in blocks).
	 * @return The nearest Player, or null if none are within range.
	 */
	public static Player getNearestPlayer(Location location, double maxDistance) {
		if (location == null || location.getWorld() == null) {
			return null;
		}

		Player nearest = null;
		double maxDistanceSquared = maxDistance * maxDistance;
		double closestSoFar = maxDistanceSquared;

		for (Player player : Bukkit.getOnlinePlayers()) {
			if (player.getWorld() != location.getWorld()) {
				continue;
			}

			double distanceSquared = player.getLocation().distanceSquared(location);
			if (distanceSquared <= closestSoFar) {
				closestSoFar = distanceSquared;
				nearest = player;
			}
		}

		return nearest;
	}

	private static java.util.UUID parseUUIDFromString(String uuidAsString) {
		String[] parts = { "0x" + uuidAsString.substring(0, 8), "0x" + uuidAsString.substring(8, 12),
				"0x" + uuidAsString.substring(12, 16), "0x" + uuidAsString.substring(16, 20),
				"0x" + uuidAsString.substring(20, 32) };

		long mostSigBits = Long.decode(parts[0]).longValue();
		mostSigBits <<= 16;
		mostSigBits |= Long.decode(parts[1]).longValue();
		mostSigBits <<= 16;
		mostSigBits |= Long.decode(parts[2]).longValue();

		long leastSigBits = Long.decode(parts[3]).longValue();
		leastSigBits <<= 48;
		leastSigBits |= Long.decode(parts[4]).longValue();

		return new java.util.UUID(mostSigBits, leastSigBits);
	}

	/**
	 * Sets the player meta.
	 *
	 * @param player the player
	 * @param str    the str
	 * @param value  the value
	 */
	public static void setPlayerMeta(JavaPlugin plugin, Player player, String str, Object value) {
		player.removeMetadata(str, plugin);
		player.setMetadata(str, new MetadataValue() {

			@Override
			public boolean asBoolean() {

				return false;
			}

			@Override
			public byte asByte() {

				return 0;
			}

			@Override
			public double asDouble() {

				return 0;
			}

			@Override
			public float asFloat() {

				return 0;
			}

			@Override
			public int asInt() {

				return 0;
			}

			@Override
			public long asLong() {

				return 0;
			}

			@Override
			public short asShort() {

				return 0;
			}

			@Override
			public String asString() {

				return null;
			}

			@Override
			public Plugin getOwningPlugin() {
				return plugin;
			}

			@Override
			public void invalidate() {
			}

			@Override
			public Object value() {
				return value;
			}

		});
	}

	public static BlockFace yawToFace(float yaw, boolean useSubCardinalDirections) {
		if (useSubCardinalDirections) {
			return radial[Math.round(yaw / 45f) & 0x7].getOppositeFace();
		}

		return axis[Math.round(yaw / 90f) & 0x3].getOppositeFace();
	}
}
