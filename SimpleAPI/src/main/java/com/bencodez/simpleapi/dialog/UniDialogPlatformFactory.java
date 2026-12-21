package com.bencodez.simpleapi.dialog;

import org.bukkit.plugin.Plugin;

/** Select a dialog adapter only when its event can be linked. */
public final class UniDialogPlatformFactory {

    private static final String PAPER_EVENT = "io.papermc.paper.event.player.PlayerCustomClickEvent";
    private static final String SPIGOT_EVENT = "org.bukkit.event.player.PlayerCustomClickEvent";

    private UniDialogPlatformFactory() {
    }

    /** @throws UnsupportedOperationException when neither dialog event is available */
    public static UniDialogPlatform create(Plugin plugin, String namespace) {
        if (usePaperAdapter(UniDialogPlatformFactory.class.getClassLoader())) {
            return new PaperUniDialogPlatform(plugin, namespace);
        }
        return new SpigotUniDialogPlatform(plugin, namespace);
    }

    public static boolean isPaper() {
        return available(UniDialogPlatformFactory.class.getClassLoader(), PAPER_EVENT);
    }

    private static boolean usePaperAdapter(ClassLoader loader) {
        if (available(loader, PAPER_EVENT)) return true;
        if (available(loader, SPIGOT_EVENT)) return false;
        throw new UnsupportedOperationException("Server lacks a supported PlayerCustomClickEvent");
    }

    private static boolean available(ClassLoader loader, String name) {
        try {
            loader.loadClass(name);
            return true;
        } catch (ClassNotFoundException | LinkageError unavailable) {
            return false;
        }
    }
}
