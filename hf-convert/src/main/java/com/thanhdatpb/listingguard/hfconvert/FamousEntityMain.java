package com.thanhdatpb.listingguard.hfconvert;

import com.thanhdatpb.listingguard.trademark.catalog.load.CatalogImport;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * CLI entrypoint for the offline Wikidata CC0 famous-entity bundle builder (ADR-093 section 3).
 *
 * <p>Reads either a pinned {@code --sparql-json=<file>} snapshot or queries {@code https://query.wikidata.org/sparql}
 * only when {@code --allow-network} is passed, filters common English words supplied via {@code --wordlist}, writes
 * {@code famous_entity.jsonl} + {@code famous-entity.report.json}, and updates {@code manifest.yaml}.
 */
public final class FamousEntityMain {

    private FamousEntityMain() {
    }

    public static void main(String[] args) throws Exception {
        System.exit(run(args, System.out, System.err));
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        try {
            Map<String, String> opts = parse(args);
            String bundleDirText = require(opts, "bundle-dir");
            String bundleVersion = require(opts, "bundle-version");
            String catalogVersion = require(opts, "catalog-version");
            LocalDate dumpDate = LocalDate.parse(require(opts, "dump-date"));
            String rulesetLoc = opts.getOrDefault("ruleset", HfConvertMain.DEFAULT_RULESET);
            TrademarkRuleset ruleset = rulesetLoc.startsWith("classpath:")
                    ? TrademarkRulesetLoader.loadClasspath(rulesetLoc.substring("classpath:".length()))
                    : TrademarkRulesetLoader.parse(Files.readString(Path.of(rulesetLoc), StandardCharsets.UTF_8));

            Set<String> commonWords = new TreeSet<>();
            String wordlistSha = null;
            if (opts.containsKey("wordlist")) {
                Path wlPath = Path.of(opts.get("wordlist"));
                byte[] wlBytes = Files.readAllBytes(wlPath);
                wordlistSha = CatalogImport.sha256(wlBytes);
                for (String line : new String(wlBytes, StandardCharsets.UTF_8).split("\\R")) {
                    if (!line.isBlank() && !line.startsWith("#")) {
                        commonWords.add(line.strip().split("\\s+")[0]);
                    }
                }
            }

            String sparqlJson;
            if (opts.containsKey("sparql-json")) {
                sparqlJson = Files.readString(Path.of(opts.get("sparql-json")), StandardCharsets.UTF_8);
            } else if (opts.containsKey("allow-network")) {
                HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
                sparqlJson = FamousEntityBuilder.fetchSparqlJson(
                        client, URI.create(FamousEntityBuilder.WIKIDATA_SPARQL_ENDPOINT));
            } else {
                throw new IllegalArgumentException("Pass --sparql-json=<file> or --allow-network to fetch Wikidata.");
            }

            FamousEntityBuilder builder = new FamousEntityBuilder(new TextNormalizer(ruleset.normalization()));
            FamousEntityBuilder.BuildReport report = builder.buildFromSparqlJson(
                    sparqlJson, Path.of(bundleDirText), bundleVersion, catalogVersion, dumpDate,
                    commonWords, wordlistSha);
            out.println("Wrote " + report.entitiesWritten() + " famous entities (skipped "
                    + report.commonWordsSkipped() + " common words), sha256=" + report.outputSha256());
            return 0;
        } catch (Exception e) {
            err.println("famous-entity-build: " + e.getMessage());
            return 1;
        }
    }

    private static Map<String, String> parse(String[] args) {
        Map<String, String> map = new LinkedHashMap<>();
        for (String arg : args) {
            if (!arg.startsWith("--")) {
                throw new IllegalArgumentException("Unexpected argument: " + arg);
            }
            String body = arg.substring(2);
            int eq = body.indexOf('=');
            if (eq < 0) {
                map.put(body, "");
            } else {
                map.put(body.substring(0, eq), body.substring(eq + 1));
            }
        }
        return map;
    }

    private static String require(Map<String, String> opts, String key) {
        String v = opts.get(key);
        if (v == null || v.isBlank()) {
            throw new IllegalArgumentException("Missing required option --" + key);
        }
        return v.strip();
    }
}
