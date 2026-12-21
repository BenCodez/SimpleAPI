package com.bencodez.simpleapi.tests.dialog;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.InvocationTargetException;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.bencodez.simpleapi.dialog.UniDialogPlatformFactory;

class UniDialogPlatformFactoryTest {
    private static final String PAPER = "io.papermc.paper.event.player.PlayerCustomClickEvent";
    private static final String SPIGOT = "org.bukkit.event.player.PlayerCustomClickEvent";

    private boolean select(Set<String> events) throws Exception {
        ClassLoader loader = new ClassLoader(null) {
            @Override public Class<?> loadClass(String name) throws ClassNotFoundException {
                if (events.contains(name)) return Object.class;
                throw new ClassNotFoundException(name);
            }
        };
        var method = UniDialogPlatformFactory.class.getDeclaredMethod("usePaperAdapter", ClassLoader.class);
        method.setAccessible(true);
        return (boolean) method.invoke(null, loader);
    }

    @Test void selectsOnlyAvailableAdapters() throws Exception {
        assertTrue(select(Set.of(PAPER)));
        assertTrue(select(Set.of(PAPER, SPIGOT)));
        assertFalse(select(Set.of(SPIGOT)));
        var failure = assertThrows(InvocationTargetException.class, () -> select(Set.of()));
        assertInstanceOf(UnsupportedOperationException.class, failure.getCause());
    }
}
