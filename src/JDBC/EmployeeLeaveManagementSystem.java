package JDBC;

import java.sql.*;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Scanner;

/**
 * ==========================================================
 *  EMPLOYEE LEAVE MANAGEMENT SYSTEM  -  JDBC Project
 * ==========================================================
 *  Tables       : employees, leave_requests, leave_balance
 *  JDBC Concepts: CRUD, PreparedStatement, Date Handling,
 *                 Transactions (commit/rollback), Validation
 *
 *  Scenario   : A company needs a system to track employee
 *               leave requests, approvals/rejections, and
 *               remaining leave balance.
 * ==========================================================
 */
public class EmployeeLeaveManagementSystem {

    // ---------- DB CONFIG ----------
    static final String URL  = "jdbc:mysql://localhost:3306/leave_db";
    static final String USER = "root";
    static final String PASS = "Tarun@1999";
    static Connection con = null;

    static final int DEFAULT_ANNUAL_LEAVES = 24;

    public static void main(String[] args) {
        try {
            Class.forName("com.mysql.cj.jdbc.Driver");
            con = DriverManager.getConnection(URL, USER, PASS);
            con.setAutoCommit(false);

            createTables(con);

            Scanner sc = new Scanner(System.in);

            while (true) {
                System.out.println("\n================ EMPLOYEE LEAVE MENU ================");
                System.out.println(" 1. Register Employee          [creates leave_balance too - TRANSACTION]");
                System.out.println(" 2. Update Employee Details");
                System.out.println(" 3. Delete Employee");
                System.out.println(" 4. View All Employees");
                System.out.println(" 5. Search Employee by Department (LIKE)");
                System.out.println(" 6. Apply for Leave");
                System.out.println(" 7. Approve / Reject Leave     [TRANSACTION]");
                System.out.println(" 8. View Leave Balance");
                System.out.println(" 9. Pending Leave Requests (JOIN)");
                System.out.println("10. Employee Leave History (JOIN)");
                System.out.println("11. Leave Usage Report (Aggregate)");
                System.out.println("12. Employees With Low Balance (custom filter)");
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
                    case 1  -> registerEmployee(con, sc);
                    case 2  -> updateEmployee(con, sc);
                    case 3  -> deleteEmployee(con, sc);
                    case 4  -> viewAllEmployees(con);
                    case 5  -> searchByDepartment(con, sc);
                    case 6  -> applyLeave(con, sc);
                    case 7  -> processLeave(con, sc);
                    case 8  -> viewLeaveBalance(con, sc);
                    case 9  -> pendingLeaveRequests(con);
                    case 10 -> employeeLeaveHistory(con, sc);
                    case 11 -> leaveUsageReport(con);
                    case 12 -> lowBalanceEmployees(con, sc);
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
    static void createTables(Connection conn) throws SQLException {
        String employees = """
            CREATE TABLE IF NOT EXISTS employees (
                emp_id      INT PRIMARY KEY AUTO_INCREMENT,
                name        VARCHAR(100) NOT NULL,
                email       VARCHAR(100) UNIQUE NOT NULL,
                department  VARCHAR(50) NOT NULL,
                join_date   DATE NOT NULL
            )
            """;

        String leaveRequests = """
            CREATE TABLE IF NOT EXISTS leave_requests (
                request_id  INT PRIMARY KEY AUTO_INCREMENT,
                emp_id      INT NOT NULL,
                start_date  DATE NOT NULL,
                end_date    DATE NOT NULL,
                reason      VARCHAR(255),
                status      VARCHAR(10) NOT NULL DEFAULT 'PENDING'
                             CHECK (status IN ('PENDING','APPROVED','REJECTED')),
                applied_on  DATE NOT NULL DEFAULT (CURRENT_DATE),
                FOREIGN KEY (emp_id) REFERENCES employees(emp_id),
                CHECK (end_date >= start_date)
            )
            """;

        String leaveBalance = """
            CREATE TABLE IF NOT EXISTS leave_balance (
                emp_id          INT PRIMARY KEY,
                total_leaves    INT NOT NULL DEFAULT 24,
                leaves_taken    INT NOT NULL DEFAULT 0,
                leaves_remaining INT NOT NULL DEFAULT 24,
                FOREIGN KEY (emp_id) REFERENCES employees(emp_id)
            )
            """;

        try (Statement stmt = conn.createStatement()) {
            stmt.execute(employees);
            stmt.execute(leaveRequests);
            stmt.execute(leaveBalance);
            conn.commit();
            System.out.println("Tables verified/created successfully.");
        } catch (SQLException e) {
            conn.rollback();
            System.out.println("Error creating tables: " + e.getMessage());
        }
    }

    // ==========================================================
    // 2. CRUD - CREATE  (2-table TRANSACTION: employee + balance)
    // ==========================================================
    static void registerEmployee(Connection conn, Scanner sc) {
        try {
            System.out.print("Name      : ");
            String name = sc.nextLine();
            System.out.print("Email     : ");
            String email = sc.nextLine();
            System.out.print("Department: ");
            String dept = sc.nextLine();
            System.out.print("Join Date (YYYY-MM-DD): ");
            String joinDateStr = sc.nextLine();

            if (!isValidEmail(email)) {
                System.out.println("Invalid email format!");
                return;
            }
            LocalDate joinDate;
            try {
                joinDate = LocalDate.parse(joinDateStr);
            } catch (Exception ex) {
                System.out.println("Invalid date format. Use YYYY-MM-DD.");
                return;
            }

            int empId;
            String insEmp = "INSERT INTO employees (name, email, department, join_date) VALUES (?,?,?,?)";
            try (PreparedStatement ps = conn.prepareStatement(insEmp, Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, name);
                ps.setString(2, email);
                ps.setString(3, dept);
                ps.setDate(4, Date.valueOf(joinDate));
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    keys.next();
                    empId = keys.getInt(1);
                }
            }

            String insBal = "INSERT INTO leave_balance (emp_id, total_leaves, leaves_taken, leaves_remaining) VALUES (?,?,0,?)";
            try (PreparedStatement ps = conn.prepareStatement(insBal)) {
                ps.setInt(1, empId);
                ps.setInt(2, DEFAULT_ANNUAL_LEAVES);
                ps.setInt(3, DEFAULT_ANNUAL_LEAVES);
                ps.executeUpdate();
            }

            conn.commit();          // both inserts succeed together
            System.out.println("Employee registered with ID " + empId + " and leave balance initialized!");

        } catch (SQLException e) {
            rollbackQuietly(conn);
            System.out.println("DB Error: " + e.getMessage() + " (duplicate email?)");
        }
    }

    // ==========================================================
    // 3. CRUD - UPDATE
    // ==========================================================
    static void updateEmployee(Connection conn, Scanner sc) {
        try {
            System.out.print("Enter Employee ID to update: ");
            int id = Integer.parseInt(sc.nextLine());
            System.out.print("New Department (blank = no change): ");
            String dept = sc.nextLine();

            if (dept.isBlank()) {
                System.out.println("Nothing to update.");
                return;
            }

            String sql = "UPDATE employees SET department = ? WHERE emp_id = ?";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, dept);
                ps.setInt(2, id);
                int rows = ps.executeUpdate();
                if (rows > 0) {
                    conn.commit();
                    System.out.println("Employee updated successfully!");
                } else {
                    System.out.println("No employee found with ID " + id);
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
    // 4. CRUD - DELETE
    // ==========================================================
    static void deleteEmployee(Connection conn, Scanner sc) {
        try {
            System.out.print("Enter Employee ID to delete: ");
            int id = Integer.parseInt(sc.nextLine());

            // delete children first to respect FK constraints (still one transaction)
            try (PreparedStatement ps1 = conn.prepareStatement("DELETE FROM leave_requests WHERE emp_id = ?")) {
                ps1.setInt(1, id);
                ps1.executeUpdate();
            }
            try (PreparedStatement ps2 = conn.prepareStatement("DELETE FROM leave_balance WHERE emp_id = ?")) {
                ps2.setInt(1, id);
                ps2.executeUpdate();
            }
            try (PreparedStatement ps3 = conn.prepareStatement("DELETE FROM employees WHERE emp_id = ?")) {
                ps3.setInt(1, id);
                int rows = ps3.executeUpdate();
                if (rows > 0) {
                    conn.commit();
                    System.out.println("Employee and related records deleted successfully!");
                } else {
                    conn.rollback();
                    System.out.println("No employee found with ID " + id);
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
    // 5. CRUD - READ (basic)
    // ==========================================================
    static void viewAllEmployees(Connection conn) {
        String sql = "SELECT * FROM employees ORDER BY emp_id";
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            printEmpHeader();
            boolean found = false;
            while (rs.next()) {
                found = true;
                printEmpRow(rs);
            }
            if (!found) System.out.println("No employees found.");
        } catch (SQLException e) {
            System.out.println("DB Error: " + e.getMessage());
        }
    }

    // ==========================================================
    // 6. CUSTOM QUERY #1 - search by department (LIKE)
    // ==========================================================
    static void searchByDepartment(Connection conn, Scanner sc) {
        System.out.print("Enter department keyword: ");
        String keyword = sc.nextLine();
        String sql = "SELECT * FROM employees WHERE department LIKE ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, "%" + keyword + "%");
            try (ResultSet rs = ps.executeQuery()) {
                printEmpHeader();
                boolean found = false;
                while (rs.next()) {
                    found = true;
                    printEmpRow(rs);
                }
                if (!found) System.out.println("No employees found in that department.");
            }
        } catch (SQLException e) {
            System.out.println("DB Error: " + e.getMessage());
        }
    }

    // ==========================================================
    // 7. APPLY LEAVE  (validated insert)
    // ==========================================================
    static void applyLeave(Connection conn, Scanner sc) {
        try {
            System.out.print("Employee ID           : ");
            int empId = Integer.parseInt(sc.nextLine());
            System.out.print("Start Date (YYYY-MM-DD): ");
            LocalDate start = LocalDate.parse(sc.nextLine());
            System.out.print("End Date (YYYY-MM-DD)  : ");
            LocalDate end = LocalDate.parse(sc.nextLine());
            System.out.print("Reason                : ");
            String reason = sc.nextLine();

            if (end.isBefore(start)) {
                System.out.println("End date cannot be before start date!");
                return;
            }

            long days = ChronoUnit.DAYS.between(start, end) + 1;

            // validate against remaining balance before inserting
            String balSql = "SELECT leaves_remaining FROM leave_balance WHERE emp_id = ?";
            int remaining;
            try (PreparedStatement ps = conn.prepareStatement(balSql)) {
                ps.setInt(1, empId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        System.out.println("Employee/leave-balance record not found.");
                        conn.rollback();
                        return;
                    }
                    remaining = rs.getInt("leaves_remaining");
                }
            }

            if (days > remaining) {
                System.out.println("Insufficient leave balance! Requested " + days + " day(s), remaining " + remaining + ".");
                conn.rollback();
                return;
            }

            String sql = "INSERT INTO leave_requests (emp_id, start_date, end_date, reason, status) VALUES (?,?,?,?,'PENDING')";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, empId);
                ps.setDate(2, Date.valueOf(start));
                ps.setDate(3, Date.valueOf(end));
                ps.setString(4, reason);
                ps.executeUpdate();
            }

            conn.commit();
            System.out.println("Leave request submitted (" + days + " day(s)), pending approval.");

        } catch (SQLException e) {
            rollbackQuietly(conn);
            System.out.println("DB Error: " + e.getMessage());
        } catch (Exception e) {
            System.out.println("Invalid input: " + e.getMessage());
        }
    }

    // ==========================================================
    // 8. APPROVE / REJECT LEAVE -- TRANSACTION (2 tables)
    // ==========================================================
    static void processLeave(Connection conn, Scanner sc) {
        try {
            System.out.print("Leave Request ID  : ");
            int reqId = Integer.parseInt(sc.nextLine());
            System.out.print("Decision (APPROVE/REJECT): ");
            String decision = sc.nextLine().trim().toUpperCase();

            if (!decision.equals("APPROVE") && !decision.equals("REJECT")) {
                System.out.println("Invalid decision. Use APPROVE or REJECT.");
                return;
            }

            String selSql = "SELECT emp_id, start_date, end_date, status FROM leave_requests WHERE request_id = ? FOR UPDATE";
            int empId;
            LocalDate start, end;
            String status;
            try (PreparedStatement ps = conn.prepareStatement(selSql)) {
                ps.setInt(1, reqId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        System.out.println("Leave request not found.");
                        conn.rollback();
                        return;
                    }
                    empId  = rs.getInt("emp_id");
                    start  = rs.getDate("start_date").toLocalDate();
                    end    = rs.getDate("end_date").toLocalDate();
                    status = rs.getString("status");
                }
            }

            if (!"PENDING".equals(status)) {
                System.out.println("This request has already been " + status + ".");
                conn.rollback();
                return;
            }

            String newStatus = decision.equals("APPROVE") ? "APPROVED" : "REJECTED";

            // 1) update leave_requests
            try (PreparedStatement ps = conn.prepareStatement("UPDATE leave_requests SET status = ? WHERE request_id = ?")) {
                ps.setString(1, newStatus);
                ps.setInt(2, reqId);
                ps.executeUpdate();
            }

            // 2) if approved, deduct from leave_balance
            if (newStatus.equals("APPROVED")) {
                long days = ChronoUnit.DAYS.between(start, end) + 1;
                String updBal = """
                    UPDATE leave_balance
                    SET leaves_taken = leaves_taken + ?,
                        leaves_remaining = leaves_remaining - ?
                    WHERE emp_id = ? AND leaves_remaining >= ?
                    """;
                try (PreparedStatement ps = conn.prepareStatement(updBal)) {
                    ps.setInt(1, (int) days);
                    ps.setInt(2, (int) days);
                    ps.setInt(3, empId);
                    ps.setInt(4, (int) days);
                    int rows = ps.executeUpdate();
                    if (rows == 0) {
                        // not enough balance anymore -> abort whole transaction
                        conn.rollback();
                        System.out.println("Approval aborted: insufficient leave balance. Rolled back.");
                        return;
                    }
                }
            }

            conn.commit();
            System.out.println("Leave request " + reqId + " has been " + newStatus + ".");

        } catch (SQLException e) {
            rollbackQuietly(conn);
            System.out.println("Transaction failed, rolled back: " + e.getMessage());
        } catch (NumberFormatException nfe) {
            System.out.println("Invalid numeric input.");
        }
    }

    // ==========================================================
    // 9. VIEW LEAVE BALANCE
    // ==========================================================
    static void viewLeaveBalance(Connection conn, Scanner sc) {
        System.out.print("Enter Employee ID: ");
        try {
            int empId = Integer.parseInt(sc.nextLine());
            String sql = """
                SELECT e.name, lb.total_leaves, lb.leaves_taken, lb.leaves_remaining
                FROM leave_balance lb
                JOIN employees e ON lb.emp_id = e.emp_id
                WHERE lb.emp_id = ?
                """;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, empId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        System.out.println("\nEmployee : " + rs.getString("name"));
                        System.out.println("Total    : " + rs.getInt("total_leaves"));
                        System.out.println("Taken    : " + rs.getInt("leaves_taken"));
                        System.out.println("Remaining: " + rs.getInt("leaves_remaining"));
                    } else {
                        System.out.println("No balance record found for this employee.");
                    }
                }
            }
        } catch (SQLException e) {
            System.out.println("DB Error: " + e.getMessage());
        } catch (NumberFormatException nfe) {
            System.out.println("Invalid ID.");
        }
    }

    // ==========================================================
    // 10. CUSTOM QUERY #2 - pending requests (JOIN)
    // ==========================================================
    static void pendingLeaveRequests(Connection conn) {
        String sql = """
            SELECT lr.request_id, e.name, e.department, lr.start_date, lr.end_date, lr.reason
            FROM leave_requests lr
            JOIN employees e ON lr.emp_id = e.emp_id
            WHERE lr.status = 'PENDING'
            ORDER BY lr.applied_on
            """;
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            System.out.println("\n---- PENDING LEAVE REQUESTS ----");
            boolean found = false;
            while (rs.next()) {
                found = true;
                System.out.printf("ReqID: %-4d | %-15s | %-10s | %s to %s | %s%n",
                        rs.getInt("request_id"), rs.getString("name"), rs.getString("department"),
                        rs.getDate("start_date"), rs.getDate("end_date"), rs.getString("reason"));
            }
            if (!found) System.out.println("No pending leave requests.");
        } catch (SQLException e) {
            System.out.println("DB Error: " + e.getMessage());
        }
    }

    // ==========================================================
    // 11. CUSTOM QUERY #3 - employee leave history (JOIN)
    // ==========================================================
    static void employeeLeaveHistory(Connection conn, Scanner sc) {
        System.out.print("Enter Employee ID: ");
        try {
            int empId = Integer.parseInt(sc.nextLine());
            String sql = """
                SELECT lr.request_id, lr.start_date, lr.end_date, lr.status, lr.reason
                FROM leave_requests lr
                WHERE lr.emp_id = ?
                ORDER BY lr.start_date DESC
                """;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, empId);
                try (ResultSet rs = ps.executeQuery()) {
                    boolean found = false;
                    while (rs.next()) {
                        found = true;
                        System.out.printf("ReqID: %-4d | %s to %s | %-9s | %s%n",
                                rs.getInt("request_id"), rs.getDate("start_date"),
                                rs.getDate("end_date"), rs.getString("status"), rs.getString("reason"));
                    }
                    if (!found) System.out.println("No leave history for this employee.");
                }
            }
        } catch (SQLException e) {
            System.out.println("DB Error: " + e.getMessage());
        } catch (NumberFormatException nfe) {
            System.out.println("Invalid ID.");
        }
    }

    // ==========================================================
    // 12. CUSTOM QUERY #4 - Aggregate: leave usage per department
    // ==========================================================
    static void leaveUsageReport(Connection conn) {
        String sql = """
            SELECT e.department,
                   COUNT(lr.request_id) AS total_requests,
                   SUM(CASE WHEN lr.status = 'APPROVED' THEN 1 ELSE 0 END) AS approved,
                   SUM(CASE WHEN lr.status = 'REJECTED' THEN 1 ELSE 0 END) AS rejected,
                   SUM(CASE WHEN lr.status = 'PENDING'  THEN 1 ELSE 0 END) AS pending
            FROM employees e
            LEFT JOIN leave_requests lr ON e.emp_id = lr.emp_id
            GROUP BY e.department
            ORDER BY e.department
            """;
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            System.out.println("\n---- LEAVE USAGE REPORT (by Department) ----");
            System.out.println("Dept            | Total | Approved | Rejected | Pending");
            while (rs.next()) {
                System.out.printf("%-15s | %-5d | %-8d | %-8d | %-7d%n",
                        rs.getString("department"), rs.getInt("total_requests"),
                        rs.getInt("approved"), rs.getInt("rejected"), rs.getInt("pending"));
            }
        } catch (SQLException e) {
            System.out.println("DB Error: " + e.getMessage());
        }
    }

    // ==========================================================
    // 13. CUSTOM QUERY #5 - employees with low remaining balance
    // ==========================================================
    static void lowBalanceEmployees(Connection conn, Scanner sc) {
        System.out.print("Show employees with balance below: ");
        try {
            int threshold = Integer.parseInt(sc.nextLine());
            String sql = """
                SELECT e.name, e.department, lb.leaves_remaining
                FROM leave_balance lb
                JOIN employees e ON lb.emp_id = e.emp_id
                WHERE lb.leaves_remaining < ?
                ORDER BY lb.leaves_remaining
                """;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, threshold);
                try (ResultSet rs = ps.executeQuery()) {
                    boolean found = false;
                    while (rs.next()) {
                        found = true;
                        System.out.printf("%-15s | %-12s | Remaining: %d%n",
                                rs.getString("name"), rs.getString("department"), rs.getInt("leaves_remaining"));
                    }
                    if (!found) System.out.println("No employees below that threshold.");
                }
            }
        } catch (SQLException e) {
            System.out.println("DB Error: " + e.getMessage());
        } catch (NumberFormatException nfe) {
            System.out.println("Invalid number.");
        }
    }

    // ==========================================================
    // Helpers
    // ==========================================================
    static void printEmpHeader() {
        System.out.println("\nID  | Name            | Email                     | Department     | Join Date");
        System.out.println("----|-----------------|---------------------------|----------------|----------");
    }

    static void printEmpRow(ResultSet rs) throws SQLException {
        System.out.printf("%-3d | %-15s | %-25s | %-14s | %-10s%n",
                rs.getInt("emp_id"), rs.getString("name"), rs.getString("email"),
                rs.getString("department"), rs.getDate("join_date"));
    }

    static boolean isValidEmail(String email) {
        return email != null && email.matches("^[\\w.+-]+@[\\w-]+\\.[a-zA-Z]{2,}$");
    }

    static void rollbackQuietly(Connection conn) {
        try { conn.rollback(); } catch (SQLException ignore) {}
    }
}