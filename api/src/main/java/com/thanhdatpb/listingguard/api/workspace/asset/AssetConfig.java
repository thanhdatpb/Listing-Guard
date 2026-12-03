package com.thanhdatpb.listingguard.api.workspace.asset;

import java.nio.file.Path;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.util.unit.DataSize;

/**
 * The image store of the listings (ADR-081 §1.4). The properties always bind, so the flag can be read; every bean exists only while
 * {@code listing-guard.workspace.assets.enabled} is true (with the workspace and the Console). The store is the local folder: the S3 or R2 one is a later
 * change that also needs the AWS SDK, which is not a dependency yet; the port {@link AssetStore} is where it plugs in.
 */
@Configuration
@EnableConfigurationProperties(AssetProperties.class)
public class AssetConfig {

    /**
     * The store. It needs only the workspace and the flag, not the Console, so the one-shot {@code admin} job (where {@code workspace purge} deletes a client's
     * images with its rows) has it too. Refuses to start with the store on and no folder.
     */
    @Bean
    @ConditionalOnExpression("${listing-guard.workspace.enabled:false} && ${listing-guard.workspace.assets.enabled:false}")
    public AssetStore assetStore(AssetProperties properties) {
        if (properties.localDir().isEmpty()) {
            throw new IllegalStateException("listing-guard.workspace.assets.enabled is true but listing-guard.workspace.assets.local-dir is empty: "
                    + "set the folder that holds the images (and back it up with the database).");
        }
        return new LocalDirAssetStore(Path.of(properties.localDir()));
    }

    /** Refuses to start with an image limit that the multipart limit would cut first without saying why. */
    @Bean
    @AssetEnabled
    public ImageIntake imageIntake(AssetProperties properties, Environment environment) {
        DataSize multipart = Binder.get(environment).bind("spring.servlet.multipart.max-file-size", DataSize.class).orElse(DataSize.ofMegabytes(1));
        if (properties.maxBytes().toBytes() > multipart.toBytes()) {
            throw new IllegalStateException("listing-guard.workspace.assets.max-bytes (" + properties.maxBytes().toBytes()
                    + " bytes) exceeds spring.servlet.multipart.max-file-size (" + multipart.toBytes()
                    + " bytes): raise LISTING_GUARD_MULTIPART_MAX_FILE_SIZE or lower the image limit.");
        }
        return new ImageIntake(properties.maxBytes().toBytes(), properties.maxPixels(), properties.decodeConcurrency());
    }
}
