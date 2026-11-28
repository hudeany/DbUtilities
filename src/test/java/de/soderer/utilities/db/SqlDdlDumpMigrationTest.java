package de.soderer.utilities.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * End-to-end tests for migrating one complete SQL dump into another with {@link SqlDdlMigrationGenerator}.
 *
 * <p>In contrast to {@link SqlDdlMigrationGeneratorTest}, which checks single DDL changes, these tests use whole dump
 * files as written by pg_dump, mysqldump or by hand, including the "noise" a dump contains (SET statements, psql meta
 * commands, functions, indexes, data rows, comments, byte order marks, Windows line endings).
 *
 * <p>Besides checking the generated statements, most tests verify the central property of a migration script:
 * <b>source dump + migration script = destination dump</b>. The migration script is appended to the source dump, the
 * result is parsed again and compared with the destination dump, which must show no structural differences anymore.
 * This only works for statements the parser understands, so it is not used for dropped tables and schemas
 * ({@code DROP TABLE} / {@code DROP SCHEMA} are ignored by {@link SqlDdlParser}).
 */
@DisplayName("SqlDdlMigrationGenerator: dump to dump migration")
class SqlDdlDumpMigrationTest {
	private static final String NO_DIFFERENCES = "-- No structural differences detected.";

	private static final String UTF8_BOM = "﻿";

	// -------------------------------------------------------------------------
	// Helpers
	// -------------------------------------------------------------------------

	/**
	 * Runs the migration generator on two dumps given as text and returns the complete migration script.
	 */
	private static String migrationScript(final String sourceDump, final String destinationDump) throws Exception {
		return migrationScript(sourceDump.getBytes(StandardCharsets.UTF_8), destinationDump.getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * Runs the migration generator on two dumps given as raw file bytes and returns the complete migration script.
	 */
	private static String migrationScript(final byte[] sourceDump, final byte[] destinationDump) throws Exception {
		final ByteArrayOutputStream output = new ByteArrayOutputStream();
		SqlDdlMigrationGenerator.diff(new ByteArrayInputStream(sourceDump), new ByteArrayInputStream(destinationDump), output);
		return output.toString(StandardCharsets.UTF_8);
	}

	/**
	 * Returns the SQL statements of a migration script without header, statistics and comment lines. Multi line
	 * statements (CREATE TABLE) are joined to a single line with normalized whitespace.
	 */
	private static List<String> statements(final String migrationScript) {
		final List<String> result = new ArrayList<>();
		final StringBuilder current = new StringBuilder();
		for (final String line : migrationScript.split("\\R")) {
			final String trimmed = line.trim();
			if (trimmed.isEmpty() || trimmed.startsWith("--")) {
				continue;
			}
			current.append(current.length() > 0 ? " " : "").append(trimmed);
			if (trimmed.endsWith(";")) {
				result.add(current.toString().replaceAll("\\s+", " ").replace("( ", "(").replace(" )", ")"));
				current.setLength(0);
			}
		}
		return result;
	}

	/**
	 * Returns the value of a statistics line like "--          added    : 3" within the given section, or 0 if the
	 * section or the line is missing (the generator omits lines with value 0).
	 */
	private static int statistic(final String migrationScript, final String section, final String label) {
		boolean inSection = false;
		for (final String line : migrationScript.split("\\R")) {
			if (line.startsWith("-- ") && !line.startsWith("--  ")) {
				inSection = line.substring(3).trim().equals(section);
			} else if (inSection && line.contains(label) && line.contains(":")) {
				return Integer.parseInt(line.substring(line.lastIndexOf(':') + 1).trim());
			}
		}
		return 0;
	}

	private static void assertNoDifferences(final String migrationScript) {
		assertTrue(migrationScript.contains(NO_DIFFERENCES), "Expected no structural differences, but got:\n" + migrationScript);
		assertTrue(statements(migrationScript).isEmpty(), "Expected no statements, but got:\n" + migrationScript);
	}

	private static void assertStatements(final String migrationScript, final String... expectedStatements) {
		assertEquals(List.of(expectedStatements), statements(migrationScript), "Unexpected statements in:\n" + migrationScript);
	}

	private static void assertContainsStatement(final String migrationScript, final String expectedStatement) {
		assertTrue(statements(migrationScript).contains(expectedStatement),
				"Expected statement «" + expectedStatement + "» in:\n" + migrationScript);
	}

	private static void assertStatementOrder(final String migrationScript, final String firstStatementStart, final String laterStatementStart) {
		final List<String> statements = statements(migrationScript);
		final int first = indexOfStatementStartingWith(statements, firstStatementStart);
		final int later = indexOfStatementStartingWith(statements, laterStatementStart);
		assertTrue(first >= 0, "Missing statement starting with «" + firstStatementStart + "» in:\n" + migrationScript);
		assertTrue(later >= 0, "Missing statement starting with «" + laterStatementStart + "» in:\n" + migrationScript);
		assertTrue(first < later, "«" + firstStatementStart + "» must come before «" + laterStatementStart + "» in:\n" + migrationScript);
	}

	private static int indexOfStatementStartingWith(final List<String> statements, final String start) {
		for (int i = 0; i < statements.size(); i++) {
			if (statements.get(i).startsWith(start)) {
				return i;
			}
		}
		return -1;
	}

	/**
	 * Checks "source dump + migration script = destination dump": the migration script is appended to the source dump
	 * and the result must have no structural differences to the destination dump (in both directions).
	 */
	private static void assertMigrationReachesDestination(final String sourceDump, final String destinationDump) throws Exception {
		final String migrationScript = migrationScript(sourceDump, destinationDump);
		final String migratedDump = sourceDump + "\n" + migrationScript;

		final String remainingDifferences = migrationScript(migratedDump, destinationDump);
		assertTrue(remainingDifferences.contains(NO_DIFFERENCES),
				"Source dump + migration script differs from destination dump.\nMigration script:\n" + migrationScript
				+ "\nRemaining differences:\n" + remainingDifferences);

		final String reverseDifferences = migrationScript(destinationDump, migratedDump);
		assertTrue(reverseDifferences.contains(NO_DIFFERENCES),
				"Destination dump differs from source dump + migration script.\nMigration script:\n" + migrationScript
				+ "\nRemaining differences:\n" + reverseDifferences);
	}

	private static byte[] utf8(final String text) {
		return text.getBytes(StandardCharsets.UTF_8);
	}

	// -------------------------------------------------------------------------
	// Plain dumps
	// -------------------------------------------------------------------------

	private static final String PLAIN_SOURCE = """
			create table test_tbl (
				id1 int,
				id2 int
			);
			""";

	private static final String PLAIN_DESTINATION = """
			create table test_tbl (
				id1 int,
				id2 int,
				id3 int
			);
			""";

	@Nested
	@DisplayName("Plain dumps without schema")
	class PlainDumps {
		@Test
		@DisplayName("additional column in destination => ADD COLUMN (reported case a.sql => b.sql)")
		void addedColumn() throws Exception {
			final String script = migrationScript(PLAIN_SOURCE, PLAIN_DESTINATION);
			assertStatements(script, "ALTER TABLE test_tbl ADD COLUMN id3 int;");
			assertEquals(1, statistic(script, "Columns", "added"));
		}

		@Test
		@DisplayName("missing column in destination => DROP COLUMN (b.sql => a.sql)")
		void droppedColumn() throws Exception {
			final String script = migrationScript(PLAIN_DESTINATION, PLAIN_SOURCE);
			assertStatements(script, "ALTER TABLE test_tbl DROP COLUMN id3;");
			assertEquals(1, statistic(script, "Columns", "dropped"));
		}

		@Test
		@DisplayName("identical dumps => no differences")
		void identicalDumps() throws Exception {
			assertNoDifferences(migrationScript(PLAIN_DESTINATION, PLAIN_DESTINATION));
		}

		@Test
		@DisplayName("source dump + migration script = destination dump")
		void migrationReachesDestination() throws Exception {
			assertMigrationReachesDestination(PLAIN_SOURCE, PLAIN_DESTINATION);
			assertMigrationReachesDestination(PLAIN_DESTINATION, PLAIN_SOURCE);
		}

		@Test
		@DisplayName("new table in empty dump => CREATE TABLE without CREATE SCHEMA for the default schema")
		void newTableInEmptyDump() throws Exception {
			final String script = migrationScript("", PLAIN_SOURCE);
			assertStatements(script, "CREATE TABLE test_tbl (id1 int, id2 int);");
		}

		@Test
		@DisplayName("all tables removed => DROP TABLE without DROP SCHEMA for the default schema")
		void allTablesRemoved() throws Exception {
			final String script = migrationScript(PLAIN_SOURCE, "");
			assertStatements(script, "DROP TABLE IF EXISTS test_tbl;");
		}
	}

	// -------------------------------------------------------------------------
	// File encoding and formatting
	// -------------------------------------------------------------------------

	@Nested
	@DisplayName("File encoding and formatting of dumps")
	class FileFormats {
		private static final String EXPECTED = "ALTER TABLE test_tbl ADD COLUMN id3 int;";

		@Test
		@DisplayName("UTF-8 byte order mark in both dumps")
		void byteOrderMarkInBothDumps() throws Exception {
			assertStatements(migrationScript(utf8(UTF8_BOM + PLAIN_SOURCE), utf8(UTF8_BOM + PLAIN_DESTINATION)), EXPECTED);
		}

		@Test
		@DisplayName("UTF-8 byte order mark only in source dump")
		void byteOrderMarkInSourceDump() throws Exception {
			assertStatements(migrationScript(utf8(UTF8_BOM + PLAIN_SOURCE), utf8(PLAIN_DESTINATION)), EXPECTED);
		}

		@Test
		@DisplayName("UTF-8 byte order mark only in destination dump")
		void byteOrderMarkInDestinationDump() throws Exception {
			assertStatements(migrationScript(utf8(PLAIN_SOURCE), utf8(UTF8_BOM + PLAIN_DESTINATION)), EXPECTED);
		}

		@Test
		@DisplayName("Windows line endings (CRLF)")
		void windowsLineEndings() throws Exception {
			assertStatements(migrationScript(PLAIN_SOURCE.replace("\n", "\r\n"), PLAIN_DESTINATION.replace("\n", "\r\n")), EXPECTED);
		}

		@Test
		@DisplayName("different keyword case, indentation and line breaks are no differences")
		void formattingIsNoDifference() throws Exception {
			final String reformatted = "CREATE   TABLE TEST_TBL(ID1 INT,\n\n    id2    Int);";
			assertNoDifferences(migrationScript(PLAIN_SOURCE, reformatted));
		}

		@Test
		@DisplayName("last statement without semicolon")
		void lastStatementWithoutSemicolon() throws Exception {
			assertStatements(migrationScript(PLAIN_SOURCE.replace(");", ")"), PLAIN_DESTINATION.replace(");", ")")), EXPECTED);
		}

		@Test
		@DisplayName("SQL comments in and around the statements")
		void sqlComments() throws Exception {
			final String commentedDestination = """
					-- Dump of test_tbl; created 2026-11-28
					/* block comment with a fake statement: create table fake (x int); */
					create table test_tbl ( -- the table
						id1 int, /* first */
						id2 int, -- second; with semicolon
						id3 int
					);
					""";
			assertStatements(migrationScript(PLAIN_SOURCE, commentedDestination), EXPECTED);
		}

		@Test
		@DisplayName("different order of tables and columns is no difference")
		void orderIsNoDifference() throws Exception {
			final String first = "CREATE TABLE a (x int, y int);\nCREATE TABLE b (z int);";
			final String second = "CREATE TABLE b (z int);\nCREATE TABLE a (y int, x int);";
			assertNoDifferences(migrationScript(first, second));
		}
	}

	// -------------------------------------------------------------------------
	// pg_dump
	// -------------------------------------------------------------------------

	/** Schema only pg_dump of version 1 of an application database */
	private static final String PG_DUMP_V1 = """
			--
			-- PostgreSQL database dump
			--

			\\restrict 9aYkWq2c7Xz

			-- Dumped from database version 16.4
			-- Dumped by pg_dump version 16.4

			SET statement_timeout = 0;
			SET lock_timeout = 0;
			SET client_encoding = 'UTF8';
			SET standard_conforming_strings = on;
			SELECT pg_catalog.set_config('search_path', '', false);
			SET check_function_bodies = false;

			--
			-- Name: app; Type: SCHEMA; Schema: -; Owner: app_owner
			--

			CREATE SCHEMA app;

			ALTER SCHEMA app OWNER TO app_owner;

			CREATE FUNCTION app.touch_changed() RETURNS trigger
			    LANGUAGE plpgsql
			    AS $$
			BEGIN
			    NEW.changed := now();
			    RETURN NEW;
			END;
			$$;

			ALTER FUNCTION app.touch_changed() OWNER TO app_owner;

			SET default_tablespace = '';

			SET default_table_access_method = heap;

			CREATE TABLE app.customer (
			    id integer NOT NULL,
			    name character varying(100) NOT NULL,
			    phone character varying(30),
			    status character varying(20) DEFAULT 'active'::character varying,
			    credit numeric(10,2) DEFAULT 0,
			    created timestamp without time zone DEFAULT now()
			);

			ALTER TABLE app.customer OWNER TO app_owner;

			COMMENT ON TABLE app.customer IS 'Customers';

			COMMENT ON COLUMN app.customer.name IS 'Full name';

			ALTER TABLE app.customer ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
			    SEQUENCE NAME app.customer_id_seq
			    START WITH 1
			    INCREMENT BY 1
			    NO MINVALUE
			    NO MAXVALUE
			    CACHE 1
			);

			CREATE TABLE app.invoice (
			    id integer NOT NULL,
			    customer_id integer NOT NULL,
			    amount numeric(12,2) NOT NULL
			);

			ALTER TABLE app.invoice OWNER TO app_owner;

			ALTER TABLE ONLY app.customer
			    ADD CONSTRAINT customer_pkey PRIMARY KEY (id);

			ALTER TABLE ONLY app.invoice
			    ADD CONSTRAINT invoice_pkey PRIMARY KEY (id);

			CREATE INDEX idx_customer_name ON app.customer USING btree (name);

			CREATE TRIGGER trg_customer_changed BEFORE UPDATE ON app.customer FOR EACH ROW EXECUTE FUNCTION app.touch_changed();

			ALTER TABLE ONLY app.invoice
			    ADD CONSTRAINT fk_invoice_customer FOREIGN KEY (customer_id) REFERENCES app.customer(id);

			--
			-- PostgreSQL database dump complete
			--

			\\unrestrict 9aYkWq2c7Xz
			""";

	/**
	 * Version 2 of the same database: column added, dropped, widened, made mandatory, default and comment changed,
	 * unique key added, new table with owner and foreign key to an existing table, new schema
	 */
	private static final String PG_DUMP_V2 = """
			--
			-- PostgreSQL database dump
			--

			\\restrict Qm3Lr8tVb1P

			-- Dumped from database version 17.2
			-- Dumped by pg_dump version 17.2

			SET statement_timeout = 0;
			SET client_encoding = 'UTF8';
			SELECT pg_catalog.set_config('search_path', '', false);

			CREATE SCHEMA app;

			ALTER SCHEMA app OWNER TO app_owner;

			CREATE SCHEMA audit;

			ALTER SCHEMA audit OWNER TO audit_owner;

			CREATE FUNCTION app.touch_changed() RETURNS trigger
			    LANGUAGE plpgsql
			    AS $$
			BEGIN
			    NEW.changed := now(); -- changed; body is no structure
			    RETURN NEW;
			END;
			$$;

			CREATE TABLE app.customer (
			    id integer NOT NULL,
			    name character varying(200) NOT NULL,
			    email character varying(255),
			    status character varying(20) DEFAULT 'new'::character varying,
			    credit numeric(10,2) DEFAULT 0,
			    created timestamp without time zone DEFAULT now() NOT NULL
			);

			ALTER TABLE app.customer OWNER TO app_owner;

			COMMENT ON TABLE app.customer IS 'Customers of the shop';

			COMMENT ON COLUMN app.customer.name IS 'Full name';

			ALTER TABLE app.customer ALTER COLUMN id ADD GENERATED BY DEFAULT AS IDENTITY (
			    SEQUENCE NAME app.customer_id_seq
			    START WITH 1
			    INCREMENT BY 1
			    NO MINVALUE
			    NO MAXVALUE
			    CACHE 1
			);

			CREATE TABLE app.invoice (
			    id integer NOT NULL,
			    customer_id integer NOT NULL,
			    amount numeric(12,2) NOT NULL
			);

			ALTER TABLE app.invoice OWNER TO app_owner;

			CREATE TABLE app.payment (
			    id integer NOT NULL,
			    invoice_id integer NOT NULL,
			    paid timestamp with time zone
			);

			ALTER TABLE app.payment OWNER TO app_owner;

			CREATE TABLE audit.log_entry (
			    id bigint NOT NULL,
			    message text
			);

			ALTER TABLE audit.log_entry OWNER TO audit_owner;

			ALTER TABLE ONLY app.customer
			    ADD CONSTRAINT customer_pkey PRIMARY KEY (id);

			ALTER TABLE ONLY app.customer
			    ADD CONSTRAINT customer_email_key UNIQUE (email);

			ALTER TABLE ONLY app.invoice
			    ADD CONSTRAINT invoice_pkey PRIMARY KEY (id);

			ALTER TABLE ONLY app.payment
			    ADD CONSTRAINT payment_pkey PRIMARY KEY (id);

			ALTER TABLE ONLY audit.log_entry
			    ADD CONSTRAINT log_entry_pkey PRIMARY KEY (id);

			CREATE INDEX idx_customer_name ON app.customer USING btree (name);

			ALTER TABLE ONLY app.invoice
			    ADD CONSTRAINT fk_invoice_customer FOREIGN KEY (customer_id) REFERENCES app.customer(id);

			ALTER TABLE ONLY app.payment
			    ADD CONSTRAINT fk_payment_invoice FOREIGN KEY (invoice_id) REFERENCES app.invoice(id);

			\\unrestrict Qm3Lr8tVb1P
			""";

	@Nested
	@DisplayName("pg_dump")
	class PgDump {
		@Test
		@DisplayName("identical structure with different dump header, SET statements and function body => no differences")
		void dumpNoiseIsNoDifference() throws Exception {
			final String otherNoise = PG_DUMP_V1
					.replace("16.4", "17.0")
					.replace("9aYkWq2c7Xz", "zzzzzzzzzzz")
					.replace("SET lock_timeout = 0;", "SET idle_in_transaction_session_timeout = 0;")
					.replace("RETURN NEW;", "RETURN NEW; -- other body");
			assertNoDifferences(migrationScript(PG_DUMP_V1, otherNoise));
		}

		@Test
		@DisplayName("column changes of an existing table")
		void columnChanges() throws Exception {
			final String script = migrationScript(PG_DUMP_V1, PG_DUMP_V2);
			assertContainsStatement(script, "ALTER TABLE app.customer ALTER COLUMN name TYPE character varying(200);");
			assertContainsStatement(script, "ALTER TABLE app.customer DROP COLUMN phone;");
			assertContainsStatement(script, "ALTER TABLE app.customer ADD COLUMN email character varying(255);");
			assertContainsStatement(script, "ALTER TABLE app.customer ALTER COLUMN status SET DEFAULT 'new';");
			assertContainsStatement(script, "ALTER TABLE app.customer ALTER COLUMN created SET NOT NULL;");
			assertEquals(1, statistic(script, "Columns", "added"));
			assertEquals(1, statistic(script, "Columns", "dropped"));
			assertEquals(1, statistic(script, "Columns", "type"));
			assertEquals(1, statistic(script, "Columns", "nullable"));
			assertEquals(1, statistic(script, "Columns", "default"));
		}

		@Test
		@DisplayName("unchanged columns, identity and primary keys produce no statements")
		void unchangedPartsProduceNoStatements() throws Exception {
			final String script = migrationScript(PG_DUMP_V1, PG_DUMP_V2);
			for (final String statement : statements(script)) {
				assertFalse(statement.contains(" credit "), "Unchanged column 'credit' must not be touched: " + statement);
				assertFalse(statement.startsWith("ALTER TABLE app.invoice"), "Unchanged table 'invoice' must not be touched: " + statement);
				assertFalse(statement.contains("customer_pkey"), "Unchanged primary key must not be touched: " + statement);
				assertFalse(statement.contains(" ALTER COLUMN id "), "Unchanged identity column must not be touched: " + statement);
			}
			assertEquals(0, statistic(script, "PK", "changed"));
		}

		@Test
		@DisplayName("table comment and unique key changes")
		void commentAndUniqueKey() throws Exception {
			final String script = migrationScript(PG_DUMP_V1, PG_DUMP_V2);
			assertContainsStatement(script, "COMMENT ON TABLE app.customer IS 'Customers of the shop';");
			assertContainsStatement(script, "ALTER TABLE app.customer ADD CONSTRAINT customer_email_key UNIQUE (email);");
			assertEquals(1, statistic(script, "Comments", "changed"));
			assertEquals(1, statistic(script, "Unique", "added"));
		}

		@Test
		@DisplayName("new tables keep primary key name, foreign key and owner")
		void newTables() throws Exception {
			final String script = migrationScript(PG_DUMP_V1, PG_DUMP_V2);
			assertContainsStatement(script, "CREATE TABLE app.payment (id integer NOT NULL, invoice_id integer NOT NULL, paid timestamp with time zone,"
					+ " CONSTRAINT payment_pkey PRIMARY KEY (id));");
			assertContainsStatement(script, "ALTER TABLE app.payment ADD CONSTRAINT fk_payment_invoice FOREIGN KEY (invoice_id) REFERENCES app.invoice (id);");
			assertContainsStatement(script, "ALTER TABLE app.payment OWNER TO app_owner;");
			assertStatementOrder(script, "CREATE TABLE app.payment", "ALTER TABLE app.payment ADD CONSTRAINT fk_payment_invoice");
			assertEquals(2, statistic(script, "Tables", "created"));
		}

		@Test
		@DisplayName("new schema is created with owner before its tables")
		void newSchema() throws Exception {
			final String script = migrationScript(PG_DUMP_V1, PG_DUMP_V2);
			assertContainsStatement(script, "CREATE SCHEMA audit;");
			assertContainsStatement(script, "ALTER SCHEMA audit OWNER TO audit_owner;");
			assertContainsStatement(script, "ALTER TABLE audit.log_entry OWNER TO audit_owner;");
			assertStatementOrder(script, "CREATE SCHEMA audit;", "CREATE TABLE audit.log_entry");
			assertEquals(1, statistic(script, "Schemas", "created"));
		}

		@Test
		@DisplayName("source dump + migration script = destination dump")
		void migrationReachesDestination() throws Exception {
			assertMigrationReachesDestination(PG_DUMP_V1, PG_DUMP_V2);
		}

		@Test
		@DisplayName("downgrade V2 => V1 drops new tables and schema")
		void downgrade() throws Exception {
			final String script = migrationScript(PG_DUMP_V2, PG_DUMP_V1);
			assertContainsStatement(script, "DROP TABLE IF EXISTS app.payment;");
			assertContainsStatement(script, "DROP TABLE IF EXISTS audit.log_entry;");
			assertContainsStatement(script, "DROP SCHEMA audit;");
			assertContainsStatement(script, "ALTER TABLE app.customer DROP COLUMN email;");
			assertContainsStatement(script, "ALTER TABLE app.customer ADD COLUMN phone character varying(30);");
			assertContainsStatement(script, "ALTER TABLE app.customer DROP CONSTRAINT IF EXISTS customer_email_key;");
			assertContainsStatement(script, "ALTER TABLE app.customer ALTER COLUMN created DROP NOT NULL;");
			assertStatementOrder(script, "DROP TABLE IF EXISTS audit.log_entry;", "DROP SCHEMA audit;");
		}

		@Test
		@DisplayName("dump with owners against dump made by \"pg_dump --no-owner\" changes no owner")
		void noOwnerDump() throws Exception {
			final String withoutOwners = PG_DUMP_V1.replaceAll("(?m)^ALTER (?:SCHEMA|TABLE|FUNCTION) \\S+ OWNER TO \\w+;$", "");
			assertNoDifferences(migrationScript(PG_DUMP_V1, withoutOwners));
			assertNoDifferences(migrationScript(withoutOwners, PG_DUMP_V1));
		}

		@Test
		@DisplayName("changed owner => OWNER TO")
		void changedOwner() throws Exception {
			final String otherOwner = PG_DUMP_V1.replace("ALTER TABLE app.invoice OWNER TO app_owner;", "ALTER TABLE app.invoice OWNER TO billing;");
			final String script = migrationScript(PG_DUMP_V1, otherOwner);
			assertStatements(script, "ALTER TABLE app.invoice OWNER TO billing;");
			assertEquals(1, statistic(script, "Owners", "changed"));
		}

		@Test
		@DisplayName("dump with data (COPY … FROM stdin) has the same structure as the schema only dump")
		void copyDataBlocks() throws Exception {
			final String withData = PG_DUMP_V1.replace("ALTER TABLE ONLY app.customer\n    ADD CONSTRAINT customer_pkey", """
					COPY app.customer (id, name, phone, status, credit, created) FROM stdin;
					1	Miller; John (Sen.)	\\N	active	0.00	2026-01-01 10:00:00
					2	O'Brian, Ann	+49 89 1234	active	12.50	2026-02-01 11:00:00
					\\.

					ALTER TABLE ONLY app.customer
					    ADD CONSTRAINT customer_pkey""");
			assertNoDifferences(migrationScript(PG_DUMP_V1, withData));
			assertNoDifferences(migrationScript(withData, PG_DUMP_V1));
		}

		@Test
		@DisplayName("dump made by \"pg_dump --clean\" (DROP before CREATE) has the same structure")
		void cleanDump() throws Exception {
			final String cleanDump = """
					ALTER TABLE ONLY app.invoice DROP CONSTRAINT IF EXISTS fk_invoice_customer;
					DROP INDEX IF EXISTS app.idx_customer_name;
					DROP TABLE IF EXISTS app.invoice;
					DROP TABLE IF EXISTS app.customer;
					DROP FUNCTION IF EXISTS app.touch_changed();
					DROP SCHEMA IF EXISTS app;
					""" + PG_DUMP_V1;
			assertNoDifferences(migrationScript(PG_DUMP_V1, cleanDump));
		}
	}

	// -------------------------------------------------------------------------
	// Statement order
	// -------------------------------------------------------------------------

	@Nested
	@DisplayName("Statement order of the migration script")
	class StatementOrder {
		@Test
		@DisplayName("foreign key of an existing table to a new table is added after the new table is created")
		void foreignKeyToNewTable() throws Exception {
			final String source = "CREATE TABLE a (id int, z_id int);";
			final String destination = """
					CREATE TABLE a (id int, z_id int);
					CREATE TABLE z (id int PRIMARY KEY);
					ALTER TABLE a ADD CONSTRAINT fk_a_z FOREIGN KEY (z_id) REFERENCES z (id);
					""";
			assertStatementOrder(migrationScript(source, destination), "CREATE TABLE z", "ALTER TABLE a ADD CONSTRAINT fk_a_z");
		}

		@Test
		@DisplayName("new table is created after the new table its foreign key references")
		void foreignKeyBetweenNewTables() throws Exception {
			final String destination = """
					CREATE TABLE b (id int, c_id int, CONSTRAINT fk_b_c FOREIGN KEY (c_id) REFERENCES c (id));
					CREATE TABLE c (id int PRIMARY KEY);
					""";
			final List<String> statements = statements(migrationScript("CREATE TABLE other (x int);", destination));
			final int createB = indexOfStatementStartingWith(statements, "CREATE TABLE b");
			final int createC = indexOfStatementStartingWith(statements, "CREATE TABLE c");
			final int addForeignKey = indexOfStatementStartingWith(statements, "ALTER TABLE b ADD CONSTRAINT fk_b_c");
			assertTrue(createB >= 0 && createC >= 0, "Both tables must be created: " + statements);
			assertTrue(createC < createB || createC < addForeignKey,
					"Referenced table c must exist before the foreign key fk_b_c is created: " + statements);
		}

		@Test
		@DisplayName("foreign key is dropped before the table it references")
		void dropForeignKeyBeforeReferencedTable() throws Exception {
			final String source = """
					CREATE TABLE p (id int PRIMARY KEY);
					CREATE TABLE ch (id int, p_id int);
					ALTER TABLE ch ADD CONSTRAINT fk_ch_p FOREIGN KEY (p_id) REFERENCES p (id);
					""";
			final String destination = "CREATE TABLE ch (id int, p_id int);";
			assertStatementOrder(migrationScript(source, destination), "ALTER TABLE ch DROP CONSTRAINT IF EXISTS fk_ch_p;", "DROP TABLE IF EXISTS p;");
		}
	}

	// -------------------------------------------------------------------------
	// mysqldump
	// -------------------------------------------------------------------------

	/** mysqldump of version 1 with data */
	private static final String MYSQL_DUMP_V1 = """
			-- MySQL dump 10.13  Distrib 8.0.39, for Linux (x86_64)
			--
			-- Host: localhost    Database: shop
			-- ------------------------------------------------------

			/*!40101 SET @OLD_CHARACTER_SET_CLIENT=@@CHARACTER_SET_CLIENT */;
			/*!40101 SET NAMES utf8mb4 */;
			/*!40014 SET @OLD_FOREIGN_KEY_CHECKS=@@FOREIGN_KEY_CHECKS, FOREIGN_KEY_CHECKS=0 */;

			--
			-- Table structure for table `article`
			--

			DROP TABLE IF EXISTS `article`;
			/*!40101 SET @saved_cs_client     = @@character_set_client */;
			/*!50503 SET character_set_client = utf8mb4 */;
			CREATE TABLE `article` (
			  `id` int NOT NULL AUTO_INCREMENT,
			  `title` varchar(50) NOT NULL,
			  `price` decimal(8,2) NOT NULL DEFAULT '0.00',
			  PRIMARY KEY (`id`),
			  UNIQUE KEY `uk_article_title` (`title`)
			) ENGINE=InnoDB AUTO_INCREMENT=3 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Articles';
			/*!40101 SET character_set_client = @saved_cs_client */;

			--
			-- Dumping data for table `article`
			--

			LOCK TABLES `article` WRITE;
			/*!40000 ALTER TABLE `article` DISABLE KEYS */;
			INSERT INTO `article` VALUES (1,'Screws; 100 pieces (M4)',4.99),(2,'Nails, small',1.50);
			/*!40000 ALTER TABLE `article` ENABLE KEYS */;
			UNLOCK TABLES;
			/*!40014 SET FOREIGN_KEY_CHECKS=@OLD_FOREIGN_KEY_CHECKS */;

			-- Dump completed on 2026-11-01 12:00:00
			""";

	@Nested
	@DisplayName("mysqldump")
	class MysqlDump {
		@Test
		@DisplayName("identical structure with different data and dump date => no differences")
		void dataIsNoDifference() throws Exception {
			final String otherData = MYSQL_DUMP_V1
					.replace("(2,'Nails, small',1.50)", "(2,'Nails, small',1.50),(3,'Glue (strong); 20ml',3.20)")
					.replace("2026-11-01 12:00:00", "2026-11-28 23:00:00")
					.replace("AUTO_INCREMENT=3", "AUTO_INCREMENT=4");
			assertNoDifferences(migrationScript(MYSQL_DUMP_V1, otherData));
		}

		@Test
		@DisplayName("column changes and table comment")
		void columnChanges() throws Exception {
			final String version2 = MYSQL_DUMP_V1
					.replace("`title` varchar(50) NOT NULL,", "`title` varchar(100) NOT NULL,\n  `stock` int DEFAULT NULL,")
					.replace("COMMENT='Articles'", "COMMENT='Articles of the shop'");
			final String script = migrationScript(MYSQL_DUMP_V1, version2);
			assertContainsStatement(script, "ALTER TABLE article ALTER COLUMN title TYPE varchar(100);");
			assertContainsStatement(script, "ALTER TABLE article ADD COLUMN stock int DEFAULT NULL;");
			assertContainsStatement(script, "COMMENT ON TABLE article IS 'Articles of the shop';");
			assertMigrationReachesDestination(MYSQL_DUMP_V1, version2);
		}

		@Test
		@DisplayName("data rows with backslash escaped quotes (mysqldump style) do not hide following tables")
		void backslashEscapedQuotes() throws Exception {
			final String withEscapedQuote = MYSQL_DUMP_V1.replace("'Nails, small'", "'Nails, it\\'s small'");
			final String version2 = withEscapedQuote + "\nCREATE TABLE `stock` (`article_id` int NOT NULL);\n";
			assertStatements(migrationScript(withEscapedQuote, version2), "CREATE TABLE stock (article_id int NOT NULL);");
		}
	}
}
