package com.ftxeven.airauctions.core.util;

import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.io.*;

// items as bytes, for storage. An array is its size, then per slot a length and the item, or -1 for an empty slot
public final class ItemSerializer {

    private static final int EMPTY = -1;

    private ItemSerializer() {
    }

    public static byte[] serialize(ItemStack item) {
        return item.serializeAsBytes();
    }

    public static ItemStack deserialize(byte[] data) {
        return ItemStack.deserializeBytes(data);
    }

    public static byte[] serializeAll(@Nullable ItemStack[] items) {
        try (ByteArrayOutputStream buffer = new ByteArrayOutputStream();
             DataOutputStream out = new DataOutputStream(buffer)) {
            out.writeInt(items.length);

            for (ItemStack item : items) {
                if (item == null || item.isEmpty()) {
                    out.writeInt(EMPTY);
                    continue;
                }

                byte[] bytes = serialize(item);
                out.writeInt(bytes.length);
                out.write(bytes);
            }

            return buffer.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Could not serialize items", e);
        }
    }

    public static @Nullable ItemStack[] deserializeAll(byte[] data) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            ItemStack[] items = new ItemStack[in.readInt()];

            for (int i = 0; i < items.length; i++) {
                int length = in.readInt();

                if (length != EMPTY) {
                    byte[] bytes = new byte[length];
                    in.readFully(bytes);
                    items[i] = deserialize(bytes);
                }
            }

            return items;
        } catch (IOException e) {
            throw new IllegalStateException("Could not deserialize items", e);
        }
    }
}