package JDBC;


import java.sql.*;
import java.util.Scanner;

/**
 * ==========================================================
 *  BANKING MANAGEMENT SYSTEM  -  JDBC Project
 * ==========================================================
 *  Tables       : customers, accounts, transactions
 *  JDBC Concepts: CRUD, PreparedStatement, Transactions
 *                 (Commit/Rollback), Exception Handling
 *
 *  Scenario   : Customers perform banking transactions -
 *               deposits, withdrawals and fund transfers.
 *  Advanced   : Prevent money deduction if a transfer fails
 *               (atomic debit + credit, rolled back together).
 * ==========================================================
 */
public class BankingManagementSystem {

    // ---------- DB CONFIG ----------
    static final String URL  = "jdbc:mysql://localhost:3306/bank_db";
    static final String USER = "root";
    static final String PASS = "Tarun@1999";
    static Connection con = null;

    public static void main(String[] args) {
        try {
            Class.forName("com.mysql.cj.jdbc.Driver");
            con = DriverManager.getConnection(URL, USER, PASS);
            con.setAutoCommit(false);

            createTables(con);

            Scanner sc = new Scanner(System.in);

            while (true) {
                System.out.println("\n===================== BANKING MENU =====================");
                System.out.println(" 1. Create Customer");
                System.out.println(" 2. Open Account                [TRANSACTION]");
                System.out.println(" 3. Update Customer Details");
                System.out.println(" 4. Close (Delete) Account");
                System.out.println(" 5. View All Accounts");
                System.out.println(" 6. Deposit                     [TRANSACTION]");
                System.out.println(" 7. Withdraw                    [TRANSACTION + validation]");
                System.out.println(" 8. Fund Transfer               [TRANSACTION - atomic]");
                System.out.println(" 9. Transaction History for Account (JOIN)");
                System.out.println("10. Accounts of a Customer (JOIN)");
                System.out.println("11. Total Balance per Customer (Aggregate)");
                System.out.println("12. Low Balance Accounts (custom filter)");
                System.out.println(" 0. Exit");
                System.out.print("Enter choice: ");

                int choice;
                try {
                    choice = Integer.parseInt(sc.nextLine().trim());
                } catch (NumberFormatException nfe) {
                    System.out.println("Invalid input. Enter a number.");
                    continue;
                }

                switch (choice) {
                    case 1  -> createCustomer(con, sc);
                    case 2  -> openAccount(con, sc);
                    case 3  -> updateCustomer(con, sc);
                    case 4  -> closeAccount(con, sc);
                    case 5  -> viewAllAccounts(con);
                    case 6  -> deposit(con, sc);
                    case 7  -> withdraw(con, sc);
                    case 8  -> transferFunds(con, sc);
                    case 9  -> transactionHistory(con, sc);
                    case 10 -> customerAccounts(con, sc);
                    case 11 -> totalBalancePerCustomer(con);
                    case 12 -> lowBalanceAccounts(con, sc);
                    case 0  -> {
                        System.out.println("Exiting... Goodbye!");
                        sc.close();
                        con.close();
                        return;
                    }
                    default -> System.out.println("Invalid choice, try again.");
                }
            }

        } catch (Exception e) {
            e.printStackTrace();
            try { if (con != null) con.rollback(); } catch (SQLException ignore) {}
        }
    }

    // ==========================================================
    // 1. CREATE TABLES (with constraints)
    // ==========================================================
    //customers  -->1-to-many--> accounts  -->1-to-many--> transactions
    //CHECK (balance >= 0)  Even if a bug in the Java code tried to write -50, MySQL itself would reject it.
    static void createTables(Connection conn) throws SQLException {
        String customers = """
            CREATE TABLE IF NOT EXISTS customers (
                customer_id INT PRIMARY KEY AUTO_INCREMENT,
                name        VARCHAR(100) NOT NULL,
                email       VARCHAR(100) UNIQUE NOT NULL,
                phone       VARCHAR(15) NOT NULL,
                address     VARCHAR(200)
            )
            """;

        String accounts = """
            CREATE TABLE IF NOT EXISTS accounts (
                account_id     INT PRIMARY KEY AUTO_INCREMENT,
                customer_id    INT NOT NULL,
                account_type   VARCHAR(20) NOT NULL CHECK (account_type IN ('SAVINGS','CURRENT')),
                balance        DECIMAL(15,2) NOT NULL DEFAULT 0 CHECK (balance >= 0), 
                created_on     DATE NOT NULL DEFAULT (CURRENT_DATE),
                FOREIGN KEY (customer_id) REFERENCES customers(customer_id)
            )
            """;

        String transactions = """
            CREATE TABLE IF NOT EXISTS transactions (
                txn_id        INT PRIMARY KEY AUTO_INCREMENT,
                account_id    INT NOT NULL,
                txn_type      VARCHAR(15) NOT NULL
                               CHECK (txn_type IN ('DEPOSIT','WITHDRAW','TRANSFER_OUT','TRANSFER_IN')),
                amount        DECIMAL(15,2) NOT NULL CHECK (amount > 0),
                txn_date      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                remarks       VARCHAR(200),
                FOREIGN KEY (account_id) REFERENCES accounts(account_id)
            )
            """;

        try (Statement stmt = conn.createStatement()) {
            stmt.execute(customers);
            stmt.execute(accounts);
            stmt.execute(transactions);
            conn.commit();
            System.out.println("Tables verified/created successfully.");
        } catch (SQLException e) {
            conn.rollback();
            System.out.println("Error creating tables: " + e.getMessage());
        }
    }

    // ==========================================================
    // 2. CRUD - CREATE (customer)
    // ==========================================================
    static void createCustomer(Connection conn, Scanner sc) {
        try {
            System.out.print("Name   : ");
            String name = sc.nextLine();
            System.out.print("Email  : ");
            String email = sc.nextLine();
            System.out.print("Phone  : ");
            String phone = sc.nextLine();
            System.out.print("Address: ");
            String address = sc.nextLine();

            if (!isValidEmail(email)) {
                System.out.println("Invalid email format!");
                return;
            }

            String sql = "INSERT INTO customers (name, email, phone, address) VALUES (?,?,?,?)";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, name);
                ps.setString(2, email);
                ps.setString(3, phone);
                ps.setString(4, address);
                int rows = ps.executeUpdate();
                if (rows > 0) {
                    conn.commit();
                    System.out.println("Customer created successfully!");
                }
            }
        } catch (SQLException e) {
            rollbackQuietly(conn);
            System.out.println("DB Error: " + e.getMessage() + " (duplicate email?)");
        }
    }

    // ==========================================================
    // 3. OPEN ACCOUNT -- TRANSACTION (account + opening deposit txn)
    // ==========================================================
    static void openAccount(Connection conn, Scanner sc) {
        try {
            System.out.print("Customer ID       : ");
            int custId = Integer.parseInt(sc.nextLine());
            System.out.print("Account Type (SAVINGS/CURRENT): ");
            String type = sc.nextLine().trim().toUpperCase();
            System.out.print("Opening Balance   : ");
            double openingBalance = Double.parseDouble(sc.nextLine());

            if (!type.equals("SAVINGS") && !type.equals("CURRENT")) {
                System.out.println("Invalid account type!");
                return;
            }
            if (openingBalance < 0) {
                System.out.println("Opening balance cannot be negative!");
                return;
            }

            int accId;
            String insAcc = "INSERT INTO accounts (customer_id, account_type, balance) VALUES (?,?,?)";
            try (PreparedStatement ps = conn.prepareStatement(insAcc, Statement.RETURN_GENERATED_KEYS))//After inserting, give me the auto-generated Account ID."
            {
                ps.setInt(1, custId);
                ps.setString(2, type);
                ps.setDouble(3, openingBalance);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    keys.next();
                    accId = keys.getInt(1);//the first column in the ResultSet.
                }
            }

            if (openingBalance > 0) {
                logTransaction(conn, accId, "DEPOSIT", openingBalance, "Opening balance");
            }

            conn.commit();
            System.out.println("Account opened successfully! Account ID: " + accId);

        } catch (SQLException e) {
            rollbackQuietly(conn);
            System.out.println("DB Error: " + e.getMessage() + " (invalid customer ID?)");
        } catch (NumberFormatException nfe) {
            System.out.println("Invalid numeric input.");
        }
    }

    // ==========================================================
    // 4. CRUD - UPDATE (customer)
    // ==========================================================
    static void updateCustomer(Connection conn, Scanner sc) {
        try {
            System.out.print("Enter Customer ID to update: ");
            int id = Integer.parseInt(sc.nextLine());
            System.out.print("New Phone (blank = no change)  : ");
            String phone = sc.nextLine();
            System.out.print("New Address (blank = no change): ");
            String address = sc.nextLine();

            StringBuilder sql = new StringBuilder("UPDATE customers SET ");
            boolean any = false;
            if (!phone.isBlank())   { sql.append("phone = ?, ");   any = true; }
            if (!address.isBlank()) { sql.append("address = ?, "); any = true; }

            if (!any) {
                System.out.println("Nothing to update.");
                return;
            }
            sql.setLength(sql.length() - 2);//remove the last comma (,) and space ( ) ex: UPDATE customers SET phone = ?, Notice the comma and space at the end.
            sql.append(" WHERE customer_id = ?");

            try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
                int idx = 1;
                if (!phone.isBlank())   ps.setString(idx++, phone);
                if (!address.isBlank()) ps.setString(idx++, address);
                ps.setInt(idx, id);

                int rows = ps.executeUpdate();
                if (rows > 0) {
                    conn.commit();
                    System.out.println("Customer updated successfully!");
                } else {
                    System.out.println("No customer found with ID " + id);
                }
            }
        } catch (SQLException e) {
            rollbackQuietly(conn);
            System.out.println("DB Error: " + e.getMessage());
        } catch (NumberFormatException nfe) {
            System.out.println("Invalid ID.");
        }
    }

    // ==========================================================
    // 5. CRUD - DELETE (close account only if balance is zero)
    // ==========================================================
    static void closeAccount(Connection conn, Scanner sc) {
        try {
            System.out.print("Enter Account ID to close: ");
            int accId = Integer.parseInt(sc.nextLine());

            String balSql = "SELECT balance FROM accounts WHERE account_id = ? FOR UPDATE";
            double balance;
            try (PreparedStatement ps = conn.prepareStatement(balSql)) {
                ps.setInt(1, accId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        System.out.println("Account not found.");
                        conn.rollback();
                        return;
                    }
                    balance = rs.getDouble("balance");
                }
            }

            if (balance > 0) {
                System.out.println("Cannot close account with a positive balance (Rs." + balance + "). Withdraw first.");
                conn.rollback();
                return;
            }

            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM accounts WHERE account_id = ?")) {
                ps.setInt(1, accId);
                int rows = ps.executeUpdate();
                if (rows > 0) {
                    conn.commit();
                    System.out.println("Account closed successfully!");
                } else {
                    conn.rollback();
                }
            }
        } catch (SQLException e) {
            rollbackQuietly(conn);
            System.out.println("DB Error: " + e.getMessage() + " (account has transaction history?)");
        } catch (NumberFormatException nfe) {
            System.out.println("Invalid ID.");
        }
    }

    // ==========================================================
    // 6. CRUD - READ (basic)
    // ==========================================================
    static void viewAllAccounts(Connection conn) {
        String sql = "SELECT * FROM accounts ORDER BY account_id";
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            System.out.println("\nAccID | CustID | Type    | Balance      | Created On");
            System.out.println("------|--------|---------|--------------|----------");
            boolean found = false;
            while (rs.next()) {
                found = true;
                System.out.printf("%-5d | %-6d | %-7s | Rs.%-9.2f | %s%n",
                        rs.getInt("account_id"), rs.getInt("customer_id"), rs.getString("account_type"),
                        rs.getDouble("balance"), rs.getDate("created_on"));
            }
            if (!found) System.out.println("No accounts found.");
        } catch (SQLException e) {
            System.out.println("DB Error: " + e.getMessage());
        }
    }

    // ==========================================================
    // 7. DEPOSIT -- TRANSACTION
    // ==========================================================
    static void deposit(Connection conn, Scanner sc) {
        try {
            System.out.print("Account ID: ");
            int accId = Integer.parseInt(sc.nextLine());
            System.out.print("Amount    : ");
            double amount = Double.parseDouble(sc.nextLine());

            if (amount <= 0) {
                System.out.println("Amount must be positive!");
                return;
            }

            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE accounts SET balance = balance + ? WHERE account_id = ?")) {
                ps.setDouble(1, amount);
                ps.setInt(2, accId);
                int rows = ps.executeUpdate();
                if (rows == 0) {
                    System.out.println("Account not found.");
                    conn.rollback();
                    return;
                }
            }

            logTransaction(conn, accId, "DEPOSIT", amount, "Cash deposit");

            conn.commit();
            System.out.println("Deposit successful!");

        } catch (SQLException e) {
            rollbackQuietly(conn);
            System.out.println("Transaction failed, rolled back: " + e.getMessage());
        } catch (NumberFormatException nfe) {
            System.out.println("Invalid numeric input.");
        }
    }

    // ==========================================================
    // 8. WITHDRAW -- TRANSACTION + validation (no overdraft)
    // ==========================================================
    static void withdraw(Connection conn, Scanner sc) {
        try {
            System.out.print("Account ID: ");
            int accId = Integer.parseInt(sc.nextLine());
            System.out.print("Amount    : ");
            double amount = Double.parseDouble(sc.nextLine());

            if (amount <= 0) {
                System.out.println("Amount must be positive!");
                return;
            }

            // atomic check-and-deduct in a single UPDATE
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE accounts SET balance = balance - ? WHERE account_id = ? AND balance >= ?")) {
                ps.setDouble(1, amount);
                ps.setInt(2, accId);
                ps.setDouble(3, amount);
                int rows = ps.executeUpdate();
                if (rows == 0) {
                    conn.rollback();
                    System.out.println("Withdrawal failed: account not found OR insufficient balance.");
                    return;
                }
            }

            logTransaction(conn, accId, "WITHDRAW", amount, "Cash withdrawal");

            conn.commit();
            System.out.println("Withdrawal successful!");

        } catch (SQLException e) {
            rollbackQuietly(conn);
            System.out.println("Transaction failed, rolled back: " + e.getMessage());
        } catch (NumberFormatException nfe) {
            System.out.println("Invalid numeric input.");
        }
    }

    // ==========================================================
    // 9. FUND TRANSFER -- ATOMIC TRANSACTION
    //    (Advanced Feature: prevent money deduction if transfer fails)
    // ==========================================================
    static void transferFunds(Connection conn, Scanner sc) {
        try {
            System.out.print("From Account ID: ");
            int fromAcc = Integer.parseInt(sc.nextLine());
            System.out.print("To Account ID  : ");
            int toAcc = Integer.parseInt(sc.nextLine());
            System.out.print("Amount         : ");
            double amount = Double.parseDouble(sc.nextLine());

            if (fromAcc == toAcc) {
                System.out.println("Cannot transfer to the same account!");
                return;
            }
            if (amount <= 0) {
                System.out.println("Amount must be positive!");
                return;
            }

            // STEP 1: debit only if sufficient balance exists (atomic condition)
            int debited;
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE accounts SET balance = balance - ? WHERE account_id = ? AND balance >= ?")) {
                ps.setDouble(1, amount);
                ps.setInt(2, fromAcc);
                ps.setDouble(3, amount);
                debited = ps.executeUpdate();
            }

            if (debited == 0) {
                conn.rollback();   // nothing was ever deducted
                System.out.println("Transfer aborted: source account missing or insufficient balance. No money was deducted.");
                return;
            }

            // STEP 2: credit destination account
            int credited;
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE accounts SET balance = balance + ? WHERE account_id = ?")) {
                ps.setDouble(1, amount);
                ps.setInt(2, toAcc);
                credited = ps.executeUpdate();
            }

            if (credited == 0) {
                // destination account doesn't exist -> ROLL BACK the debit too!
                conn.rollback();
                System.out.println("Transfer aborted: destination account not found. Debit reversed automatically (rollback).");
                return;
            }

            // STEP 3: log both legs of the transfer
            logTransaction(conn, fromAcc, "TRANSFER_OUT", amount, "Transfer to account " + toAcc);
            logTransaction(conn, toAcc,   "TRANSFER_IN",  amount, "Transfer from account " + fromAcc);

            conn.commit();      // only now is money actually moved
            System.out.println("Transfer successful! Rs." + amount + " moved from A/C " + fromAcc + " to A/C " + toAcc);

        } catch (SQLException e) {
            rollbackQuietly(conn);   // guarantees no partial deduction ever persists
            System.out.println("Transfer failed, fully rolled back (no money lost): " + e.getMessage());
        } catch (NumberFormatException nfe) {
            System.out.println("Invalid numeric input.");
        }
    }

    // ==========================================================
    // 10. CUSTOM QUERY #1 - transaction history for an account (JOIN-style)
    // ==========================================================
    static void transactionHistory(Connection conn, Scanner sc) {
        System.out.print("Enter Account ID: ");
        try {
            int accId = Integer.parseInt(sc.nextLine());
            String sql = """
                SELECT t.txn_id, t.txn_type, t.amount, t.txn_date, t.remarks, a.balance
                FROM transactions t
                JOIN accounts a ON t.account_id = a.account_id
                WHERE t.account_id = ?
                ORDER BY t.txn_date DESC
                """;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, accId);
                try (ResultSet rs = ps.executeQuery()) {
                    boolean found = false;
                    while (rs.next()) {
                        found = true;
                        System.out.printf("TxnID: %-5d | %-13s | Rs.%-10.2f | %s | %s%n",
                                rs.getInt("txn_id"), rs.getString("txn_type"), rs.getDouble("amount"),
                                rs.getTimestamp("txn_date"), rs.getString("remarks"));
                    }
                    if (!found) System.out.println("No transactions found for this account.");
                }
            }
        } catch (SQLException e) {
            System.out.println("DB Error: " + e.getMessage());
        } catch (NumberFormatException nfe) {
            System.out.println("Invalid ID.");
        }
    }

    // ==========================================================
    // 11. CUSTOM QUERY #2 - all accounts of a customer (JOIN)
    // ==========================================================
    static void customerAccounts(Connection conn, Scanner sc) {
        System.out.print("Enter Customer ID: ");
        try {
            int custId = Integer.parseInt(sc.nextLine());
            String sql = """
                SELECT c.name, a.account_id, a.account_type, a.balance
                FROM accounts a
                JOIN customers c ON a.customer_id = c.customer_id
                WHERE c.customer_id = ?
                """;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, custId);
                try (ResultSet rs = ps.executeQuery()) {
                    boolean found = false;
                    while (rs.next()) {
                        found = true;
                        System.out.printf("Customer: %-15s | AccID: %-5d | %-7s | Rs.%.2f%n",
                                rs.getString("name"), rs.getInt("account_id"),
                                rs.getString("account_type"), rs.getDouble("balance"));
                    }
                    if (!found) System.out.println("No accounts found for this customer.");
                }
            }
        } catch (SQLException e) {
            System.out.println("DB Error: " + e.getMessage());
        } catch (NumberFormatException nfe) {
            System.out.println("Invalid ID.");
        }
    }

    // ==========================================================
    // 12. CUSTOM QUERY #3 - Aggregate: total balance per customer
    // ==========================================================
    //Without COALESCE --> Priya --> SUM(balance) --> NULL
    //With COALESCE    --> Priya --> SUM(balance) --> 0
    //With LEFT JOIN   --> Priya is still shown. 
   
    static void totalBalancePerCustomer(Connection conn) {
        String sql = """
            SELECT c.customer_id, c.name, COUNT(a.account_id) AS num_accounts,
                   COALESCE(SUM(a.balance), 0) AS total_balance
            FROM customers c
            LEFT JOIN accounts a ON c.customer_id = a.customer_id
            GROUP BY c.customer_id, c.name
            ORDER BY total_balance DESC
            """;
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            System.out.println("\n---- TOTAL BALANCE PER CUSTOMER ----");
            System.out.println("CustID | Name            | # Accounts | Total Balance");
            while (rs.next()) {
                System.out.printf("%-6d | %-15s | %-10d | Rs.%.2f%n",
                        rs.getInt("customer_id"), rs.getString("name"),
                        rs.getInt("num_accounts"), rs.getDouble("total_balance"));
            }
        } catch (SQLException e) {
            System.out.println("DB Error: " + e.getMessage());
        }
    }

    // ==========================================================
    // 13. CUSTOM QUERY #4 - low balance accounts (custom filter)
    // ==========================================================
    static void lowBalanceAccounts(Connection conn, Scanner sc) {
        System.out.print("Show accounts with balance below: ");
        try {
            double threshold = Double.parseDouble(sc.nextLine());
            String sql = """
                SELECT a.account_id, c.name, a.account_type, a.balance
                FROM accounts a
                JOIN customers c ON a.customer_id = c.customer_id
                WHERE a.balance < ?
                ORDER BY a.balance
                """;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setDouble(1, threshold);
                try (ResultSet rs = ps.executeQuery()) {
                    boolean found = false;
                    while (rs.next()) {
                        found = true;
                        System.out.printf("AccID: %-5d | %-15s | %-7s | Rs.%.2f%n",
                                rs.getInt("account_id"), rs.getString("name"),
                                rs.getString("account_type"), rs.getDouble("balance"));
                    }
                    if (!found) System.out.println("No accounts below that threshold.");
                }
            }
        } catch (SQLException e) {
            System.out.println("DB Error: " + e.getMessage());
        } catch (NumberFormatException nfe) {
            System.out.println("Invalid amount.");
        }
    }

    // ==========================================================
    // Helpers
    // ==========================================================
    static void logTransaction(Connection conn, int accId, String type, double amount, String remarks) throws SQLException {
        String sql = "INSERT INTO transactions (account_id, txn_type, amount, remarks) VALUES (?,?,?,?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, accId);
            ps.setString(2, type);
            ps.setDouble(3, amount);
            ps.setString(4, remarks);
            ps.executeUpdate();
        }
    }

    static boolean isValidEmail(String email) {
        return email != null && email.matches("^[\\w.+-]+@[\\w-]+\\.[a-zA-Z]{2,}$");
    }

    static void rollbackQuietly(Connection conn) {
        try { conn.rollback(); } catch (SQLException ignore) {}
    }
}
