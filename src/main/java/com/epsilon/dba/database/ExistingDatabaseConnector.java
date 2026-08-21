package com.epsilon.dba.database;

import com.epsilon.dba.config.DatabaseContext;
import com.epsilon.dba.config.DatabaseSourceType;
import com.epsilon.dba.util.DbConnection;

import java.sql.Connection;
import java.util.Scanner;

public class ExistingDatabaseConnector {

    public static DatabaseContext load(Scanner sc) {
        System.out.println("============================================================");
        System.out.println("EXISTING POSTGRESQL DATABASE");
        System.out.println("============================================================");
        
        System.out.print("Host (default: localhost): ");
        String host = sc.nextLine().trim();
        if (host.isEmpty()) host = "localhost";

        System.out.print("Port (default: 5432): ");
        String port = sc.nextLine().trim();
        if (port.isEmpty()) port = "5432";

        System.out.print("Database: ");
        String db = sc.nextLine().trim();
        
        System.out.print("Username: ");
        String user = sc.nextLine().trim();

        System.out.print("Password: ");
        // Ideally use java.io.Console().readPassword() but standard System.in reading might be needed in IDEs
        String password = "";
        if (System.console() != null) {
            char[] passChars = System.console().readPassword();
            if (passChars != null) password = new String(passChars);
        } else {
            password = sc.nextLine().trim();
        }

        DatabaseContext ctx = new DatabaseContext(
            DatabaseSourceType.EXISTING_POSTGRESQL,
            host,
            port,
            db,
            user
        );
        
        System.out.println("\n============================================================");
        System.out.println("CONNECTION TEST");
        System.out.println("============================================================");
        System.out.printf("Host       : %s%n", host);
        System.out.printf("Port       : %s%n", port);
        System.out.printf("Database   : %s%n", db);
        System.out.printf("User       : %s%n", user);

        DbConnection.setActiveSessionPassword(password);
        DatabaseContext.setActiveContext(ctx);

        boolean connected = false;
        try (Connection conn = DbConnection.getConnection()) {
            if (conn.isValid(5)) {
                connected = true;
                System.out.println("Status     : CONNECTED");
            }
        } catch (Exception e) {
            System.out.println("Status     : FAILED");
            System.out.println("\nReason:\n" + e.getMessage());
            System.out.println("\nPossible causes:");
            System.out.println("- PostgreSQL is not running");
            System.out.println("- Incorrect host/port");
            System.out.println("- Invalid credentials");
            System.out.println("- Database does not exist");
            System.out.println("- Network/firewall issue");
            System.out.println("- Insufficient permissions");
            DbConnection.clearActiveSessionPassword();
            DatabaseContext.setActiveContext(null);
            return null;
        }

        if (connected) {
            DatabaseProfiler.profile(ctx);
        }

        return ctx;
    }
}
