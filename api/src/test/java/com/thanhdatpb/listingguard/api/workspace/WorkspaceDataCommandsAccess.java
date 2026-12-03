package com.thanhdatpb.listingguard.api.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientRepository;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** The package-private table list of the purge, for a test of another package. */
public final class WorkspaceDataCommandsAccess {

    private WorkspaceDataCommandsAccess() {
    }

    public static List<String> tables() {
        return WorkspaceDataCommands.TABLES;
    }

    /** The export of a client into a folder, as the admin command does it. */
    public static Path export(JdbcTemplate jdbc, ClientRepository clients, ObjectMapper mapper, TransactionTemplate transaction, Client client, Path folder) throws java.io.IOException {
        return new WorkspaceDataCommands(jdbc, clients, mapper, transaction, new PrintStream(new ByteArrayOutputStream())).export(client, folder.toString(), false);
    }

    /** The purge of a client, with the confirmation code the command asks for. */
    public static void purge(JdbcTemplate jdbc, ClientRepository clients, ObjectMapper mapper, TransactionTemplate transaction, Client client) {
        WorkspaceDataCommands data = new WorkspaceDataCommands(jdbc, clients, mapper, transaction, new PrintStream(new ByteArrayOutputStream()));
        data.purge(client, WorkspaceDataCommands.confirmationCode(client.getId(), data.counts(client.getId())));
    }

    /** The purge of a client with the image store on: the rows and the image files of the client go. Returns what the command printed. */
    public static String purge(JdbcTemplate jdbc, ClientRepository clients, ObjectMapper mapper, TransactionTemplate transaction, Client client,
                               com.thanhdatpb.listingguard.api.workspace.asset.AssetStore store) {
        ByteArrayOutputStream printed = new ByteArrayOutputStream();
        WorkspaceDataCommands data = new WorkspaceDataCommands(jdbc, clients, mapper, transaction, new PrintStream(printed));
        if (store != null) {
            data.setAssetStore(new org.springframework.beans.factory.support.StaticListableBeanFactory(java.util.Map.of("store", store))
                    .getBeanProvider(com.thanhdatpb.listingguard.api.workspace.asset.AssetStore.class));
        }
        data.purge(client, WorkspaceDataCommands.confirmationCode(client.getId(), data.counts(client.getId())));
        return printed.toString(java.nio.charset.StandardCharsets.UTF_8);
    }
}
