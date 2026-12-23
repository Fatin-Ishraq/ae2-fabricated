package appeng.util;

import java.util.function.Consumer;

import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.Extension;
import org.junit.jupiter.api.extension.ExtensionContext;

import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.impl.FabricLoaderImpl;
import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponentInitializers;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistrySetBuilder;
import net.minecraft.core.registries.Registries;
import appeng.init.InitDispenserBehavior;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;

/**
 * FABRIC: Tests run under fabric-loader-junit. Bootstraps Minecraft and runs the main and dedicated server
 * entrypoints of all mods once, which registers AE2's content (NeoForge starts an ephemeral server for this).
 */
public class BootstrapMinecraftExtension implements Extension, BeforeAllCallback {
    private static boolean modInitialized;
    private static RuntimeException bootstrapFailure;

    @Override
    public void beforeAll(ExtensionContext context) {
        ensureBootstrapped();
    }

    public static synchronized void ensureBootstrapped() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();

        if (bootstrapFailure != null) throw bootstrapFailure;
        if (!modInitialized) {
            try {
            invokeEntrypoints("main", ModInitializer.class, ModInitializer::onInitialize);
            invokeEntrypoints("server", DedicatedServerModInitializer.class,
                    DedicatedServerModInitializer::onInitializeServer);
            // Item and other data components are bound when a server loads its registries
            BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(createTestWorldLookup())
                    .forEach(DataComponentInitializers.PendingComponents::apply);
            modInitialized = true;
            } catch (RuntimeException failure) {
                bootstrapFailure = failure;
                throw failure;
            }
        }
    }

    // Unit tests do not start a datapack-loading server. Populate the same dispenser data
    // entries used by the production data pack, in addition to vanilla's entries.
    public static HolderLookup.Provider createTestWorldLookup() {
        var vanilla = VanillaRegistries.createWorldLookup();
        var base = HolderLookup.Provider.create(vanilla.listRegistries()
                .filter(registry -> !registry.key().equals(Registries.DISPENSE_BEHAVIOR)));
        return new RegistrySetBuilder().add(Registries.DISPENSE_BEHAVIOR, ctx -> {
            vanilla.lookupOrThrow(Registries.DISPENSE_BEHAVIOR).listElements()
                    .forEach(entry -> ctx.register(entry.key(), entry.value()));
            InitDispenserBehavior.bootstrap(ctx);
        }).build(base);
    }

    private static <T> void invokeEntrypoints(String name, Class<T> type, Consumer<? super T> invoker) {
        for (var container : FabricLoaderImpl.INSTANCE.getEntrypointContainers(name, type)) {
            invoker.accept(container.getEntrypoint());
        }
    }
}
