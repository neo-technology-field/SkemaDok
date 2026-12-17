package com.neo4j.skemadok.seeder;

import com.neo4j.skemadok.generation.PlaceholderValueGenerator;
import com.neo4j.skemadok.generation.PropertyValueGenerator;
import com.neo4j.skemadok.generation.SeedOptions;
import com.neo4j.skemadok.generation.SeedPlan;
import com.neo4j.skemadok.model.SchemaDocument;
import org.neo4j.driver.Driver;

/**
 * Entry point for materialising a Neo4j database from a captured {@link SchemaDocument}.
 *
 * The class is a thin orchestrator around three collaborators. {@link SeedPlanner} checks
 * seedability and builds the {@link SeedPlan}. {@link PlanReporter} prints the plan. {@link SeedExecutor}
 * runs the plan against a live driver.
 *
 * The constructor takes only the value generator strategy. Everything else arrives per call.
 */
public class SchemaSeeder {

    private final PropertyValueGenerator valueGenerator;

    public SchemaSeeder() {
        this(new PlaceholderValueGenerator());
    }

    public SchemaSeeder(PropertyValueGenerator valueGenerator) {
        this.valueGenerator = valueGenerator;
    }

    /**
     * Builds a {@link SeedPlan} without touching the database. Throws {@link IllegalStateException}
     * when HIERARCHY chains or TAG annotations are inconsistent, or a uniqueness obligation
     * refers to properties not owned by its constrained label.
     */
    public SeedPlan plan(SchemaDocument schema, SeedOptions options) {
        return new SeedPlanner(schema, options.scale()).plan();
    }

    /**
     * Builds the plan and logs the upfront breakdown, then returns the plan. Useful when the
     * caller needs to act on the plan further: e.g., to drive a Parquet export rather than
     * executing against a live database.
     */
    public SeedPlan planAndReport(SchemaDocument schema, SeedOptions options) {
        var plan = plan(schema, options);
        new PlanReporter(plan, options).logBreakdown();
        return plan;
    }

    /**
     * Builds the plan and prints the breakdown without touching the database. Convenient for
     * {@code --dry-run} from the CLI. Uses no driver.
     */
    public void dryRun(SchemaDocument schema, SeedOptions options) {
        var plan = plan(schema, options);
        new PlanReporter(plan, options).logBreakdown();
    }

    /**
     * Builds the plan, prints the breakdown, and (unless {@link SeedOptions#dryRun()} is set)
     * executes the plan against {@code driver}.
     */
    public SeedPlan seed(Driver driver, SchemaDocument schema, SeedOptions options) {
        var plan = plan(schema, options);
        new PlanReporter(plan, options).logBreakdown();
        if (options.dryRun()) {
            return plan;
        }
        new SeedExecutor(driver, valueGenerator, options).execute(schema, plan);
        return plan;
    }
}
