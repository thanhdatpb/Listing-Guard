package com.thanhdatpb.listingguard.api.workspace.project;

import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.bulk.DelimitedText;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Brand;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The {@code project} commands of the admin job (ADR-066): the first set-up of the projects of a client from one file instead of a page for each.
 *
 * <pre>
 * project import &lt;file.csv&gt; --client=&lt;id|name&gt; [--dry-run]
 * project list --client=&lt;id|name&gt;
 * </pre>
 *
 * <p>The file has a header row and the columns {@code project} (the name, required), {@code project_code}, {@code brand}, {@code brand_code},
 * {@code email} and {@code role} ({@code SELLER}, {@code REVIEWER} or {@code LEAD}); in any order. A row names a project and may also name a
 * brand of it and a person of it, so one file can carry the four projects, their brands and the people (project, e-mail, role). A project or brand
 * that already exists (same name, ignoring case) is kept as it is; a person who is already in the project gets the role of the file. A person must
 * already have a console account of the client ({@code account import}). It is all or nothing: every row is checked first, every problem is listed
 * with its line, and nothing is written when there is one. A second run of the same file changes nothing. The log names ids and counts, never an e-mail.
 */
@Component
@Profile("admin")
@ProjectsEnabled
public class ProjectDataCommands {

    public static final String USAGE = """
              project import <file.csv> --client=<id|name> [--dry-run]   (ADR-066: projects, brands and people from one file; columns project, project_code, brand, brand_code, email, role)
              project list --client=<id|name>   (ADR-066: the projects, brands and people of a client)
            """;

    static final int MAX_ROWS = 2000;
    private static final Logger log = LoggerFactory.getLogger(ProjectDataCommands.class);

    private final ClientRepository clients;
    private final ProjectStore store;
    private final ConsoleAccountRepository people;
    private final TransactionTemplate transactions;
    private final ProjectMigration migration;
    private final PrintStream out;

    @org.springframework.beans.factory.annotation.Autowired
    public ProjectDataCommands(ClientRepository clients, ProjectStore store, ConsoleAccountRepository people, TransactionTemplate transactions,
                               ProjectMigration migration) {
        this(clients, store, people, transactions, migration, System.out);
    }

    public ProjectDataCommands(ClientRepository clients, ProjectStore store, ConsoleAccountRepository people, TransactionTemplate transactions,
                        ProjectMigration migration, PrintStream out) {
        this.clients = clients;
        this.store = store;
        this.people = people;
        this.transactions = transactions;
        this.migration = migration;
        this.out = out;
    }

    private record Line(int line, String project, String projectCode, String brand, String brandCode, String email, ProjectRole role) {
    }

    /** What a run did or would do. */
    public record Result(boolean dryRun, int projectsCreated, int brandsCreated, int membersAdded, int membersChanged, int unchanged,
                         List<String> problems) {

        public boolean ok() {
            return problems.isEmpty();
        }
    }

    public void execute(ApplicationArguments arguments) {
        List<String> args = arguments.getNonOptionArgs();
        if (args.size() < 2) {
            throw new IllegalArgumentException("Usage:\n" + USAGE);
        }
        Client client = client(option(arguments, "client"));
        switch (args.get(1)) {
            case "import" -> {
                if (args.size() < 3) {
                    throw new IllegalArgumentException("Missing the CSV file to import.\n" + USAGE);
                }
                Path file = Path.of(args.get(2));
                String text;
                try {
                    if (Files.size(file) > 1_000_000) {
                        throw new IllegalArgumentException("The file is larger than 1000000 bytes.");
                    }
                    text = Files.readString(file, StandardCharsets.UTF_8);
                } catch (IOException e) {
                    throw new IllegalArgumentException("The file " + file + " cannot be read.");
                }
                Result result = importTable(client.getId(), text, arguments.containsOption("dry-run"));
                if (!result.ok()) {
                    result.problems().forEach(p -> out.println("Problem, " + p));
                    throw new IllegalArgumentException("Nothing was written: " + result.problems().size() + " problem(s) in the file.");
                }
                out.println((result.dryRun() ? "Dry run: would create " : "Created ") + result.projectsCreated() + " projects, " + result.brandsCreated()
                        + " brands; " + result.membersAdded() + " people added, " + result.membersChanged() + " roles changed, " + result.unchanged()
                        + " rows already as the file says.");
            }
            case "list" -> list(client);
            default -> throw new IllegalArgumentException("Unknown project command '" + args.get(1) + "'.\n" + USAGE);
        }
    }

    private static String option(ApplicationArguments arguments, String name) {
        List<String> values = arguments.getOptionValues(name);
        return values == null || values.isEmpty() ? null : values.get(0);
    }

    private Client client(String id) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("--client=<id|name> is required.");
        }
        try {
            return clients.findById(UUID.fromString(id.strip())).orElseThrow(() -> new IllegalArgumentException("No client has this id."));
        } catch (IllegalArgumentException notAnId) {
            if (id.strip().matches("[0-9a-fA-F-]{36}")) {
                throw notAnId;
            }
            return clients.findByName(id.strip()).orElseThrow(() -> new IllegalArgumentException("No client is named '" + id.strip() + "'."));
        }
    }

    private void list(Client client) {
        migration.ensure(client.getId());
        Map<UUID, ProjectStore.Summary> summaries = store.summaries(client.getId());
        out.println(String.format("%-28s %-10s %-4s %8s %8s %8s", "PROJECT", "CODE", "ON", "ACCOUNTS", "BRANDS", "PEOPLE"));
        for (Project project : store.projects(client.getId())) {
            ProjectStore.Summary summary = summaries.getOrDefault(project.id(), new ProjectStore.Summary(0, 0, 0));
            out.println(String.format("%-28s %-10s %-4s %8d %8d %8d", project.name(), project.code(), project.enabled() ? "yes" : "no", summary.accounts(),
                    summary.brands(), summary.members()));
        }
    }

    /** Checks the file and, unless {@code dryRun}, writes it. Public for the tests. */
    public Result importTable(UUID clientId, String text, boolean dryRun) {
        List<String> problems = new ArrayList<>();
        List<Line> lines = read(text, problems);
        if (!problems.isEmpty()) {
            return new Result(dryRun, 0, 0, 0, 0, 0, sorted(problems));
        }
        migration.ensure(clientId);
        Map<String, Project> projects = new HashMap<>();
        store.projects(clientId).forEach(p -> projects.put(key(p.name()), p));
        Map<String, UUID> accounts = new HashMap<>();
        for (ConsoleAccount account : people.findByClientIdOrderByEmail(clientId)) {
            accounts.put(account.getEmail().toLowerCase(Locale.ROOT), account.getId());
        }
        Set<String> plannedProjects = new HashSet<>();
        Set<String> plannedBrands = new HashSet<>();
        Map<String, Set<String>> codes = new HashMap<>();
        projects.values().forEach(p -> codes.computeIfAbsent("", k -> new HashSet<>()).add(p.code().toLowerCase(Locale.ROOT)));
        for (Line line : lines) {
            if (!projects.containsKey(key(line.project())) && line.projectCode() != null
                    && codes.computeIfAbsent("", k -> new HashSet<>()).contains(line.projectCode().toLowerCase(Locale.ROOT)) && !plannedProjects.contains(key(line.project()))) {
                problems.add("line " + line.line() + ": the project code '" + line.projectCode() + "' is used by another project");
            }
            if (line.email() != null && !accounts.containsKey(line.email())) {
                problems.add("line " + line.line() + ": no console account of this client has this e-mail; create it with 'account import' first");
            }
            if (line.projectCode() != null && !projects.containsKey(key(line.project()))) {
                codes.get("").add(line.projectCode().toLowerCase(Locale.ROOT));
            }
            plannedProjects.add(key(line.project()));
        }
        if (!problems.isEmpty()) {
            return new Result(dryRun, 0, 0, 0, 0, 0, sorted(problems));
        }
        int[] counts = new int[5]; // projects, brands, added, changed, unchanged
        Runnable apply = () -> {
            Map<String, Project> known = new HashMap<>(projects);
            Map<UUID, Map<String, Brand>> brands = new HashMap<>();
            for (Line line : lines) {
                boolean touched = false;
                Project project = known.get(key(line.project()));
                if (project == null) {
                    Set<String> taken = new HashSet<>();
                    known.values().forEach(p -> taken.add(p.code().toLowerCase(Locale.ROOT)));
                    String code = line.projectCode() != null ? line.projectCode() : ProjectCodes.suggest(line.project(), taken);
                    project = dryRun ? new Project(UUID.randomUUID(), clientId, line.project(), code, null, true, java.time.Instant.now())
                            : store.createProject(clientId, line.project(), code, null);
                    known.put(key(line.project()), project);
                    counts[0]++;
                    touched = true;
                }
                if (line.brand() != null) {
                    final UUID projectId = project.id();
                    Map<String, Brand> mine = brands.computeIfAbsent(projectId, id -> {
                        Map<String, Brand> found = new HashMap<>();
                        if (!dryRun || projects.values().stream().anyMatch(p -> p.id().equals(id))) {
                            store.brands(clientId, id).forEach(b -> found.put(key(b.name()), b));
                        }
                        return found;
                    });
                    if (!mine.containsKey(key(line.brand()))) {
                        Set<String> taken = new HashSet<>();
                        mine.values().forEach(b -> taken.add(b.code().toLowerCase(Locale.ROOT)));
                        String code = line.brandCode() != null ? line.brandCode() : ProjectCodes.suggest(line.brand(), taken);
                        Brand brand = dryRun ? new Brand(UUID.randomUUID(), clientId, projectId, line.brand(), code, true)
                                : store.createBrand(clientId, projectId, line.brand(), code);
                        mine.put(key(line.brand()), brand);
                        counts[1]++;
                        touched = true;
                    }
                }
                if (line.email() != null) {
                    UUID person = accounts.get(line.email());
                    ProjectRole current = dryRun && !projects.containsKey(key(line.project())) ? null : store.memberships(clientId, person).get(project.id());
                    if (current == null) {
                        counts[2]++;
                        touched = true;
                    } else if (current != line.role()) {
                        counts[3]++;
                        touched = true;
                    }
                    if (!dryRun && current != line.role()) {
                        store.putMember(clientId, project.id(), person, line.role(), null);
                    }
                }
                if (!touched) {
                    counts[4]++;
                }
            }
        };
        if (dryRun) {
            apply.run();
        } else {
            transactions.executeWithoutResult(status -> apply.run());
            log.info("Project import for client {}: {} projects, {} brands, {} people added, {} roles changed", clientId, counts[0], counts[1], counts[2], counts[3]);
        }
        return new Result(dryRun, counts[0], counts[1], counts[2], counts[3], counts[4], List.of());
    }

    private static String key(String name) {
        return name.strip().toLowerCase(Locale.ROOT);
    }

    private static List<Line> read(String text, List<String> problems) {
        char delimiter = DelimitedText.detectDelimiter(text);
        List<DelimitedText.Row> table;
        try {
            table = DelimitedText.parse(text, delimiter).rows();
        } catch (DelimitedText.FormatException e) {
            problems.add("the file cannot be read: " + e.getMessage());
            return List.of();
        }
        Map<String, Integer> columns = null;
        List<Line> lines = new ArrayList<>();
        Map<String, Integer> firstLine = new LinkedHashMap<>();
        int rows = 0;
        for (DelimitedText.Row row : table) {
            if (row.blank()) {
                continue;
            }
            if (columns == null) {
                columns = header(row.cells());
                if (!columns.containsKey("project")) {
                    problems.add("line " + row.line() + ": the header has no 'project' column");
                    return List.of();
                }
                continue;
            }
            if (++rows > MAX_ROWS) {
                problems.add("line " + row.line() + ": more than " + MAX_ROWS + " rows; split the file");
                break;
            }
            String project = cell(row, columns, "project");
            String projectCode = cell(row, columns, "project_code");
            String brand = cell(row, columns, "brand");
            String brandCode = cell(row, columns, "brand_code");
            String email = cell(row, columns, "email").toLowerCase(Locale.ROOT);
            String roleCell = cell(row, columns, "role");
            int before = problems.size();
            if (project.isEmpty() || project.codePointCount(0, project.length()) > ProjectStore.NAME_MAX) {
                problems.add("line " + row.line() + ": the project name is empty or longer than " + ProjectStore.NAME_MAX + " characters");
            }
            if (!projectCode.isEmpty() && !ProjectCodes.valid(projectCode)) {
                problems.add("line " + row.line() + ": the project code is not letters, digits, - and _ (16 characters at most)");
            }
            if (brand.codePointCount(0, brand.length()) > ProjectStore.NAME_MAX) {
                problems.add("line " + row.line() + ": the brand name is longer than " + ProjectStore.NAME_MAX + " characters");
            }
            if (!brandCode.isEmpty() && !ProjectCodes.valid(brandCode)) {
                problems.add("line " + row.line() + ": the brand code is not letters, digits, - and _ (16 characters at most)");
            }
            ProjectRole role = null;
            if (!email.isEmpty()) {
                if (!email.matches("[^\\s@,;]+@[^\\s@,;]+\\.[^\\s@,;]+") || email.length() > 254) {
                    problems.add("line " + row.line() + ": '" + email + "' is not an e-mail address");
                }
                role = ProjectRole.parse(fold(roleCell)).orElse(null);
                if (role == null) {
                    problems.add("line " + row.line() + ": the role '" + roleCell + "' is not SELLER, REVIEWER or LEAD");
                }
            }
            if (problems.size() > before) {
                continue;
            }
            String id = key(project) + "|" + key(brand) + "|" + email;
            Integer earlier = firstLine.putIfAbsent(id, row.line());
            if (earlier != null) {
                problems.add("line " + row.line() + ": the same project, brand and e-mail are already on line " + earlier);
                continue;
            }
            lines.add(new Line(row.line(), project, projectCode.isEmpty() ? null : projectCode, brand.isEmpty() ? null : brand,
                    brandCode.isEmpty() ? null : brandCode, email.isEmpty() ? null : email, role));
        }
        if (columns == null) {
            problems.add("the file has no header row; the first row names the columns: project, project_code, brand, brand_code, email, role");
        } else if (rows == 0) {
            problems.add("the file has a header and no rows");
        }
        return lines;
    }

    private static String fold(String text) {
        return text.strip().toUpperCase(Locale.ROOT);
    }

    private static Map<String, Integer> header(List<String> cells) {
        Map<String, Integer> columns = new HashMap<>();
        for (int i = 0; i < cells.size(); i++) {
            String name = switch (squash(cells.get(i))) {
                case "project", "projectname", "duan" -> "project";
                case "projectcode", "projectshortcode" -> "project_code";
                case "brand", "brandname", "thuonghieu" -> "brand";
                case "brandcode", "brandshortcode" -> "brand_code";
                case "email", "emailaddress", "mail" -> "email";
                case "role", "vaitro" -> "role";
                default -> null;
            };
            if (name != null) {
                columns.putIfAbsent(name, i);
            }
        }
        return columns;
    }

    private static String squash(String header) {
        String decomposed = Normalizer.normalize(header.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        StringBuilder out = new StringBuilder();
        for (char c : decomposed.toCharArray()) {
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                out.append(c);
            } else if (c == 'đ') {
                out.append('d');
            }
        }
        return out.toString();
    }

    private static String cell(DelimitedText.Row row, Map<String, Integer> columns, String name) {
        Integer index = columns.get(name);
        return index == null || index >= row.cells().size() ? "" : row.cells().get(index).strip();
    }

    private static List<String> sorted(List<String> problems) {
        return problems.stream().sorted(java.util.Comparator.comparingInt(ProjectDataCommands::lineOf)).toList();
    }

    private static int lineOf(String problem) {
        if (problem.startsWith("line ")) {
            try {
                return Integer.parseInt(problem.substring(5, problem.indexOf(':')));
            } catch (RuntimeException e) {
                return Integer.MAX_VALUE;
            }
        }
        return Integer.MAX_VALUE;
    }
}
