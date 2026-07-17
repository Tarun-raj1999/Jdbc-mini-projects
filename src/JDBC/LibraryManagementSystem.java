package JDBC;


import java.sql.*;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Scanner;

/**
 * ==========================================================
 *  LIBRARY MANAGEMENT SYSTEM  -  JDBC Project
 * ==========================================================
 *  Tables       : books, members, book_issues
 *  JDBC Concepts: CRUD, PreparedStatement, Joins,
 *                 Transactions (commit/rollback), Validation
 *
 *  Scenario   : A library wants to manage books and the
 *               issue / return of books to its members,
 *               including fine calculation for late returns.
 * ==========================================================
 */
public class LibraryManagementSystem {

    // ---------- DB CONFIG ----------
    static final String URL  = "jdbc:mysql://localhost:3306/library_db";
    static final String USER = "root";
    static final String PASS = "Tarun@1999";
    static Connection con = null;

    static final double FINE_PER_DAY = 5.0;   // Rs.5/day after 14 days
    static final int    ALLOWED_DAYS = 14;

    public static void main(String[] args) {
        try {
            Class.forName("com.mysql.cj.jdbc.Driver");
            con = DriverManager.getConnection(URL, USER, PASS);
            con.setAutoCommit(false);      // manual transaction control

            createTables(con);             // create tables with constraints

            Scanner sc = new Scanner(System.in);

            while (true) {
                System.out.println("\n===================== LIBRARY MENU =====================");
                System.out.println(" 1. Add Book");
                System.out.println(" 2. Add Member");
                System.out.println(" 3. Update Book Details");
                System.out.println(" 4. Delete Book");
                System.out.println(" 5. View All Books");
                System.out.println(" 6. Search Book by Title (LIKE query)");
                System.out.println(" 7. Issue Book               [TRANSACTION]");
                System.out.println(" 8. Return Book (with Fine)  [TRANSACTION]");
                System.out.println(" 9. View Currently Issued Books (JOIN)");
                System.out.println("10. View a Member's Issue History (JOIN)");
                System.out.println("11. Overdue Books Report (JOIN + date filter)");
                System.out.println("12. Book Count by Availability (Aggregate)");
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
                    case 1  -> addBook(con, sc);
                    case 2  -> addMember(con, sc);
                    case 3  -> updateBook(con, sc);
                    case 4  -> deleteBook(con, sc);
                    case 5  -> viewAllBooks(con);
                    case 6  -> searchBookByTitle(con, sc);
                    case 7  -> issueBook(con, sc);
                    case 8  -> returnBook(con, sc);
                    case 9  -> viewIssuedBooks(con);
                    case 10 -> memberIssueHistory(con, sc);
                    case 11 -> overdueReport(con);
                    case 12 -> bookAvailabilityCount(con);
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
        String books = """
            CREATE TABLE IF NOT EXISTS books (
                book_id      INT PRIMARY KEY AUTO_INCREMENT,
                title        VARCHAR(150) NOT NULL,
                author       VARCHAR(100) NOT NULL,
                isbn         VARCHAR(20) UNIQUE NOT NULL,
                total_copies INT NOT NULL CHECK (total_copies >= 0),
                available_copies INT NOT NULL CHECK (available_copies >= 0)
            )
            """;

        String members = """
            CREATE TABLE IF NOT EXISTS members (
                member_id   INT PRIMARY KEY AUTO_INCREMENT,
                name        VARCHAR(100) NOT NULL,
                email       VARCHAR(100) UNIQUE NOT NULL,
                phone       VARCHAR(15) NOT NULL,
                join_date   DATE NOT NULL DEFAULT (CURRENT_DATE)
            )
            """;

        String bookIssues = """
            CREATE TABLE IF NOT EXISTS book_issues (
                issue_id    INT PRIMARY KEY AUTO_INCREMENT,
                book_id     INT NOT NULL,
                member_id   INT NOT NULL,
                issue_date  DATE NOT NULL,
                due_date    DATE NOT NULL,
                return_date DATE NULL,
                fine_amount DECIMAL(10,2) DEFAULT 0,
                status      VARCHAR(10) NOT NULL DEFAULT 'ISSUED'
                             CHECK (status IN ('ISSUED','RETURNED')),
                FOREIGN KEY (book_id)   REFERENCES books(book_id),
                FOREIGN KEY (member_id) REFERENCES members(member_id)
            )
            """;

        try (Statement stmt = conn.createStatement()) {
            stmt.execute(books);
            stmt.execute(members);
            stmt.execute(bookIssues);
            conn.commit();
            System.out.println("Tables verified/created successfully.");
        } catch (SQLException e) {
            conn.rollback();
            System.out.println("Error creating tables: " + e.getMessage());
        }
    }

    // ==========================================================
    // 2. CRUD - CREATE
    // ==========================================================
    static void addBook(Connection conn, Scanner sc) {
        try {
            System.out.print("Title       : ");
            String title = sc.nextLine();
            System.out.print("Author      : ");
            String author = sc.nextLine();
            System.out.print("ISBN        : ");
            String isbn = sc.nextLine();
            System.out.print("Total Copies: ");
            int copies = Integer.parseInt(sc.nextLine());

            if (!isValidCopies(copies)) {
                System.out.println("Invalid copies. Must be >= 0.");
                return;
            }

            String sql = "INSERT INTO books (title, author, isbn, total_copies, available_copies) VALUES (?,?,?,?,?)";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, title);
                ps.setString(2, author);
                ps.setString(3, isbn);
                ps.setInt(4, copies);
                ps.setInt(5, copies);
                int rows = ps.executeUpdate();
                if (rows > 0) {
                    conn.commit();
                    System.out.println("Book added successfully!");
                }
            }
        } catch (SQLException e) {
            rollbackQuietly(conn);
            System.out.println("DB Error: " + e.getMessage() + "  (duplicate ISBN?)");
        } catch (Exception e) {
            System.out.println("Invalid input: " + e.getMessage());
        }
    }

    static void addMember(Connection conn, Scanner sc) {
        try {
            System.out.print("Name : ");
            String name = sc.nextLine();
            System.out.print("Email: ");
            String email = sc.nextLine();
            System.out.print("Phone: ");
            String phone = sc.nextLine();

            if (!isValidEmail(email)) {
                System.out.println("Invalid email format!");
                return;
            }

            String sql = "INSERT INTO members (name, email, phone) VALUES (?,?,?)";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, name);
                ps.setString(2, email);
                ps.setString(3, phone);
                int rows = ps.executeUpdate();
                if (rows > 0) {
                    conn.commit();
                    System.out.println("Member registered successfully!");
                }
            }
        } catch (SQLException e) {
            rollbackQuietly(conn);
            System.out.println("DB Error: " + e.getMessage() + "  (duplicate email?)");
        }
    }

    // ==========================================================
    // 3. CRUD - UPDATE
    // ==========================================================
    static void updateBook(Connection conn, Scanner sc) {
        try {
            System.out.print("Enter Book ID to update: ");
            int id = Integer.parseInt(sc.nextLine());
            System.out.print("New Title (blank = no change): ");
            String title = sc.nextLine();
            System.out.print("New Author (blank = no change): ");
            String author = sc.nextLine();

            StringBuilder sql = new StringBuilder("UPDATE books SET ");
            boolean any = false;
            if (!title.isBlank())  { sql.append("title = ?, ");  any = true; }
            if (!author.isBlank()) { sql.append("author = ?, "); any = true; }

            if (!any) {
                System.out.println("Nothing to update.");
                return;
            }
            sql.setLength(sql.length() - 2);   // trim trailing comma
            sql.append(" WHERE book_id = ?");

            try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
                int idx = 1;
                if (!title.isBlank())  ps.setString(idx++, title);
                if (!author.isBlank()) ps.setString(idx++, author);
                ps.setInt(idx, id);

                int rows = ps.executeUpdate();
                if (rows > 0) {
                    conn.commit();
                    System.out.println("Book updated successfully!");
                } else {
                    System.out.println("No book found with ID " + id);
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
    static void deleteBook(Connection conn, Scanner sc) {
        try {
            System.out.print("Enter Book ID to delete: ");
            int id = Integer.parseInt(sc.nextLine());

            String sql = "DELETE FROM books WHERE book_id = ?";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, id);
                int rows = ps.executeUpdate();
                if (rows > 0) {
                    conn.commit();
                    System.out.println("Book deleted successfully!");
                } else {
                    System.out.println("No book found with ID " + id);
                }
            }
        } catch (SQLException e) {
            rollbackQuietly(conn);
            // FK violation if the book is currently linked to book_issues
            System.out.println("DB Error: " + e.getMessage() + " (book may have issue history)");
        } catch (NumberFormatException nfe) {
            System.out.println("Invalid ID.");
        }
    }

    // ==========================================================
    // 5. CRUD - READ (basic)
    // ==========================================================
    static void viewAllBooks(Connection conn) {
        String sql = "SELECT * FROM books ORDER BY book_id";
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            printBookHeader();
            boolean found = false;
            while (rs.next()) {
                found = true;
                printBookRow(rs);
            }
            if (!found) System.out.println("No books found.");
        } catch (SQLException e) {
            System.out.println("DB Error: " + e.getMessage());
        }
    }

    // ==========================================================
    // 6. CUSTOM QUERY #1 - Search by title (LIKE)
    // ==========================================================
    static void searchBookByTitle(Connection conn, Scanner sc) {
        System.out.print("Enter title keyword: ");
        String keyword = sc.nextLine();
        String sql = "SELECT * FROM books WHERE title LIKE ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, "%" + keyword + "%");
            try (ResultSet rs = ps.executeQuery()) {
                printBookHeader();
                boolean found = false;
                while (rs.next()) {
                    found = true;
                    printBookRow(rs);
                }
                if (!found) System.out.println("No matching books found.");
            }
        } catch (SQLException e) {
            System.out.println("DB Error: " + e.getMessage());
        }
    }

    // ==========================================================
    // 7. ISSUE BOOK  --  TRANSACTION (2 tables, all-or-nothing)
    // ==========================================================
    static void issueBook(Connection conn, Scanner sc) {
        try {
            System.out.print("Book ID  : ");
            int bookId = Integer.parseInt(sc.nextLine());
            System.out.print("Member ID: ");
            int memberId = Integer.parseInt(sc.nextLine());

            // 1) validate availability
            String checkSql = "SELECT available_copies FROM books WHERE book_id = ? FOR UPDATE";
            int available;
            try (PreparedStatement ps = conn.prepareStatement(checkSql)) {
                ps.setInt(1, bookId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        System.out.println("Book not found.");
                        conn.rollback();
                        return;
                    }
                    available = rs.getInt("available_copies");
                }
            }

            if (available <= 0) {
                System.out.println("No copies available for issue!");
                conn.rollback();
                return;
            }

            LocalDate issueDate = LocalDate.now();
            LocalDate dueDate   = issueDate.plusDays(ALLOWED_DAYS);

            // 2) insert into book_issues
            String insertSql = "INSERT INTO book_issues (book_id, member_id, issue_date, due_date, status) VALUES (?,?,?,?,'ISSUED')";
            try (PreparedStatement ps = conn.prepareStatement(insertSql)) {
                ps.setInt(1, bookId);
                ps.setInt(2, memberId);
                ps.setDate(3, Date.valueOf(issueDate));
                ps.setDate(4, Date.valueOf(dueDate));
                ps.executeUpdate();
            }

            // 3) decrement available_copies
            String updateSql = "UPDATE books SET available_copies = available_copies - 1 WHERE book_id = ?";
            try (PreparedStatement ps = conn.prepareStatement(updateSql)) {
                ps.setInt(1, bookId);
                ps.executeUpdate();
            }

            conn.commit();     // COMMIT both changes together
            System.out.println("Book issued successfully! Due date: " + dueDate);

        } catch (SQLException e) {
            rollbackQuietly(conn);   // ROLLBACK on any failure -> no partial update
            System.out.println("Transaction failed, rolled back: " + e.getMessage());
        } catch (NumberFormatException nfe) {
            System.out.println("Invalid numeric input.");
        }
    }

    // ==========================================================
    // 8. RETURN BOOK  --  TRANSACTION + Fine Calculation
    // ==========================================================
    static void returnBook(Connection conn, Scanner sc) {
        try {
            System.out.print("Issue ID: ");
            int issueId = Integer.parseInt(sc.nextLine());

            String selSql = "SELECT book_id, due_date, status FROM book_issues WHERE issue_id = ? FOR UPDATE";
            int bookId;
            LocalDate dueDate;
            String status;
            try (PreparedStatement ps = conn.prepareStatement(selSql)) {
                ps.setInt(1, issueId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        System.out.println("Issue record not found.");
                        conn.rollback();
                        return;
                    }
                    bookId   = rs.getInt("book_id");
                    dueDate  = rs.getDate("due_date").toLocalDate();
                    status   = rs.getString("status");
                }
            }

            if ("RETURNED".equals(status)) {
                System.out.println("This book has already been returned.");
                conn.rollback();
                return;
            }

            LocalDate returnDate = LocalDate.now();
            long lateDays = ChronoUnit.DAYS.between(dueDate, returnDate);
            double fine = lateDays > 0 ? lateDays * FINE_PER_DAY : 0.0;

            // 1) update book_issues
            String updIssue = "UPDATE book_issues SET return_date = ?, fine_amount = ?, status = 'RETURNED' WHERE issue_id = ?";
            try (PreparedStatement ps = conn.prepareStatement(updIssue)) {
                ps.setDate(1, Date.valueOf(returnDate));
                ps.setDouble(2, fine);
                ps.setInt(3, issueId);
                ps.executeUpdate();
            }

            // 2) increment available_copies
            String updBook = "UPDATE books SET available_copies = available_copies + 1 WHERE book_id = ?";
            try (PreparedStatement ps = conn.prepareStatement(updBook)) {
                ps.setInt(1, bookId);
                ps.executeUpdate();
            }

            conn.commit();
            System.out.printf("Book returned! Late days: %d, Fine: Rs.%.2f%n", Math.max(lateDays, 0), fine);

        } catch (SQLException e) {
            rollbackQuietly(conn);
            System.out.println("Transaction failed, rolled back: " + e.getMessage());
        } catch (NumberFormatException nfe) {
            System.out.println("Invalid numeric input.");
        }
    }

    // ==========================================================
    // 9. CUSTOM QUERY #2 - Currently issued books (3-way JOIN)
    // ==========================================================
    static void viewIssuedBooks(Connection conn) {
        String sql = """
            SELECT bi.issue_id, b.title, m.name AS member_name,
                   bi.issue_date, bi.due_date
            FROM book_issues bi
            JOIN books   b ON bi.book_id   = b.book_id
            JOIN members m ON bi.member_id = m.member_id
            WHERE bi.status = 'ISSUED'
            ORDER BY bi.due_date
            """;
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            System.out.println("\nIssueID | Title                | Member          | Issue Date | Due Date");
            System.out.println("--------|----------------------|-----------------|------------|----------");
            boolean found = false;
            while (rs.next()) {
                found = true;
                System.out.printf("%-7d | %-20s | %-15s | %-10s | %-10s%n",
                        rs.getInt("issue_id"), rs.getString("title"),
                        rs.getString("member_name"), rs.getDate("issue_date"),
                        rs.getDate("due_date"));
            }
            if (!found) System.out.println("No books are currently issued.");
        } catch (SQLException e) {
            System.out.println("DB Error: " + e.getMessage());
        }
    }

    // ==========================================================
    // 10. CUSTOM QUERY #3 - Member issue history (JOIN)
    // ==========================================================
    static void memberIssueHistory(Connection conn, Scanner sc) {
        System.out.print("Enter Member ID: ");
        try {
            int memberId = Integer.parseInt(sc.nextLine());
            String sql = """
                SELECT b.title, bi.issue_date, bi.due_date, bi.return_date,
                       bi.fine_amount, bi.status
                FROM book_issues bi
                JOIN books b ON bi.book_id = b.book_id
                WHERE bi.member_id = ?
                ORDER BY bi.issue_date DESC
                """;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, memberId);
                try (ResultSet rs = ps.executeQuery()) {
                    boolean found = false;
                    while (rs.next()) {
                        found = true;
                        System.out.printf("Title: %-20s | Issued: %-10s | Due: %-10s | Returned: %-10s | Fine: %.2f | %s%n",
                                rs.getString("title"), rs.getDate("issue_date"),
                                rs.getDate("due_date"), rs.getDate("return_date"),
                                rs.getDouble("fine_amount"), rs.getString("status"));
                    }
                    if (!found) System.out.println("No issue history for this member.");
                }
            }
        } catch (SQLException e) {
            System.out.println("DB Error: " + e.getMessage());
        } catch (NumberFormatException nfe) {
            System.out.println("Invalid member ID.");
        }
    }

    // ==========================================================
    // 11. CUSTOM QUERY #4 - Overdue report (JOIN + date filter)
    // ==========================================================
    static void overdueReport(Connection conn) {
        String sql = """
            SELECT b.title, m.name, m.phone, bi.due_date,
                   DATEDIFF(CURDATE(), bi.due_date) AS days_overdue
            FROM book_issues bi
            JOIN books   b ON bi.book_id   = b.book_id
            JOIN members m ON bi.member_id = m.member_id
            WHERE bi.status = 'ISSUED' AND bi.due_date < CURDATE()
            ORDER BY days_overdue DESC
            """;
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            System.out.println("\n---- OVERDUE BOOKS ----");
            boolean found = false;
            while (rs.next()) {
                found = true;
                System.out.printf("%-20s | %-15s | %-12s | Due: %-10s | %d day(s) overdue%n",
                        rs.getString("title"), rs.getString("name"), rs.getString("phone"),
                        rs.getDate("due_date"), rs.getInt("days_overdue"));
            }
            if (!found) System.out.println("No overdue books. Great!");
        } catch (SQLException e) {
            System.out.println("DB Error: " + e.getMessage());
        }
    }

    // ==========================================================
    // 12. CUSTOM QUERY #5 - Aggregate: availability summary
    // ==========================================================
    static void bookAvailabilityCount(Connection conn) {
        String sql = """
            SELECT
                COUNT(*)                              AS total_titles,
                SUM(total_copies)                      AS total_copies,
                SUM(available_copies)                  AS available_copies,
                SUM(total_copies - available_copies)   AS issued_copies
            FROM books
            """;
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            if (rs.next()) {
                System.out.println("\n---- LIBRARY STOCK SUMMARY ----");
                System.out.println("Total Titles      : " + rs.getInt("total_titles"));
                System.out.println("Total Copies      : " + rs.getInt("total_copies"));
                System.out.println("Available Copies  : " + rs.getInt("available_copies"));
                System.out.println("Currently Issued  : " + rs.getInt("issued_copies"));
            }
        } catch (SQLException e) {
            System.out.println("DB Error: " + e.getMessage());
        }
    }

    // ==========================================================
    // Helpers
    // ==========================================================
    static void printBookHeader() {
        System.out.println("\nID  | Title                | Author          | ISBN         | Total | Available");
        System.out.println("----|----------------------|-----------------|--------------|-------|----------");
    }

    static void printBookRow(ResultSet rs) throws SQLException {
        System.out.printf("%-3d | %-20s | %-15s | %-12s | %-5d | %-5d%n",
                rs.getInt("book_id"), rs.getString("title"), rs.getString("author"),
                rs.getString("isbn"), rs.getInt("total_copies"), rs.getInt("available_copies"));
    }

    static boolean isValidCopies(int copies) {
        return copies >= 0;
    }

    static boolean isValidEmail(String email) {
        return email != null && email.matches("^[\\w.+-]+@[\\w-]+\\.[a-zA-Z]{2,}$");
    }

    static void rollbackQuietly(Connection conn) {
        try { conn.rollback(); } catch (SQLException ignore) {}
    }
}
