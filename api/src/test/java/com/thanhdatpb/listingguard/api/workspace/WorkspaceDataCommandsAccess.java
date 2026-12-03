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

    /** The export by a job that can reach the folder of the pictures (ADR-081). */
    public static Path export(JdbcTemplate jdbc, ClientRepository clients, ObjectMapper mapper, TransactionTemplate transaction, Client client, Path folder,
                              com.thanhdatpb.listingguard.api.workspace.assets.AssetStore assets) {
        WorkspaceDataCommands data = new WorkspaceDataCommands(jdbc, clients, mapper, transaction, new PrintStream(new ByteArrayOutputStream()));
        data.setAssetStore(assets);
        return data.export(client, folder.toString(), false);
    }

    /** The purge by a job that can reach the folder of the pictures (ADR-081). */
    public static void purge(JdbcTemplate jdbc, ClientRepository clients, ObjectMapper mapper, TransactionTemplate transaction, Client client,
                             com.thanhdatpb.listingguard.api.workspace.assets.AssetStore assets) {
        WorkspaceDataCommands data = new WorkspaceDataCommands(jdbc, clients, mapper, transaction, new PrintStream(new ByteArrayOutputStream()));
        data.setAssetStore(assets);
        data.purge(client, WorkspaceDataCommands.confirmationCode(client.getId(), data.counts(client.getId())));
    }

    /** The purge of a client, with the confirmation code the command asks for. */
    public static void purge(JdbcTemplate jdbc, ClientRepository clients, ObjectMapper mapper, TransactionTemplate transaction, Client client) {
        WorkspaceDataCommands data = new WorkspaceDataCommands(jdbc, clients, mapper, transaction, new PrintStream(new ByteArrayOutputStream()));
        data.purge(client, WorkspaceDataCommands.confirmationCode(client.getId(), data.counts(client.getId())));
    }
}
