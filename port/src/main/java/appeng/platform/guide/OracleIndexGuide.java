package appeng.platform.guide;

import java.io.IOException;

import com.google.gson.JsonObject;

import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.GsonHelper;

/**
 * FABRIC: Shows the AE2 guide in Oracle Index (https://modrinth.com/mod/oracle-index), an optional client mod.
 * <p>
 * Upstream shows the guide with GuideME, which is NeoForge-only. The port ships the guide converted to an Oracle
 * Index book ({@code assets/oracle_index/books/ae2}, made by {@code tools/convert_guide_to_oracle.py}). Oracle Index
 * opens an item's page by itself when ALT is held over the item's tooltip; this class opens the book from the guide
 * item and from the help buttons of AE2 screens. Oracle Index is called reflectively, so it stays optional and is no
 * build dependency.
 */
public final class OracleIndexGuide {
    private static final Logger LOG = LoggerFactory.getLogger(OracleIndexGuide.class);

    private static final String MOD_ID = "oracle_index";
    private static final String WIKI_ID = "ae2";
    /** Maps GuideME page paths (such as "items-blocks-machines/drive.md") to Oracle Index book entries. */
    private static final ResourceLocation PAGE_MAP = ResourceLocation.fromNamespaceAndPath("ae2fabric",
            "oracle_guide_pages.json");
    private static final ResourceLocation START_PAGE = ResourceLocation.fromNamespaceAndPath(MOD_ID,
            "books/" + WIKI_ID + "/docs/index.mdx");

    private OracleIndexGuide() {
    }

    public static boolean isAvailable() {
        return FabricLoader.getInstance().isModLoaded(MOD_ID);
    }

    /**
     * Opens the book at the page for the given guide anchor, or at its start page.
     *
     * @return false if Oracle Index is not installed or could not be opened.
     */
    public static boolean open(PageAnchor anchor) {
        if (!isAvailable()) {
            return false;
        }
        var entry = findEntry(anchor.pageId());
        try {
            // OracleClient.openScreen(String wikiId, ResourceLocation entryId, Screen parent)
            var client = Class.forName("rearth.oracle.OracleClient");
            var openScreen = client.getMethod("openScreen", String.class, ResourceLocation.class, Screen.class);
            openScreen.invoke(null, WIKI_ID, entry != null ? entry : START_PAGE, Minecraft.getInstance().screen);
            return true;
        } catch (ReflectiveOperationException | LinkageError e) {
            LOG.warn("Could not open the AE2 guide in Oracle Index", e);
            return false;
        }
    }

    @Nullable
    private static ResourceLocation findEntry(ResourceLocation pageId) {
        if (!"ae2".equals(pageId.getNamespace())) {
            return null;
        }
        var resource = Minecraft.getInstance().getResourceManager().getResource(PAGE_MAP);
        if (resource.isEmpty()) {
            return null;
        }
        try (var reader = resource.get().openAsReader()) {
            JsonObject map = GsonHelper.parse(reader);
            var entry = GsonHelper.getAsString(map, pageId.getPath(), null);
            return entry != null ? ResourceLocation.tryParse(entry) : null;
        } catch (IOException | RuntimeException e) {
            LOG.warn("Could not read {}", PAGE_MAP, e);
            return null;
        }
    }
}
