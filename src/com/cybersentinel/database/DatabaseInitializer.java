package com.cybersentinel.database;

import com.cybersentinel.config.AppConfig;
import com.cybersentinel.security.PasswordUtil;

import java.sql.*;
import java.util.regex.Pattern;

public final class DatabaseInitializer {

    private static final Pattern SAFE_DB_NAME = Pattern.compile("^[a-zA-Z0-9_]+$");

    private DatabaseInitializer() {}

    public static void initialize() throws SQLException {
        // 1. Obtain connection, creating the target database if it does not exist yet (fresh MySQL install)
        try (Connection conn = openOrCreateDatabase()) {
            ensureSchema(conn);
            ensureRoles(conn);
            ensureSettings(conn);
            ensureDefaultAccounts(conn);
            ensureThreatIntelSeed(conn);
            ensureDemoIncidents(conn);
        }
    }

    private static Connection openOrCreateDatabase() throws SQLException {
        try {
            return DatabaseConnection.getConnection();
        } catch (SQLException e) {
            // MySQL error 1049 (SQLState 42000) = Unknown database
            if (e.getErrorCode() == 1049 || (e.getMessage() != null && e.getMessage().toLowerCase().contains("unknown database"))) {
                ensureDatabaseExists();
                return DatabaseConnection.getConnection();
            }
            throw e;
        }
    }

    private static void ensureDatabaseExists() throws SQLException {
        String fullUrl = AppConfig.getDbUrl();
        int queryIdx = fullUrl.indexOf('?');
        String basePart = (queryIdx >= 0) ? fullUrl.substring(0, queryIdx) : fullUrl;
        String queryPart = (queryIdx >= 0) ? fullUrl.substring(queryIdx) : "";

        int schemeEnd = basePart.indexOf("://");
        if (schemeEnd < 0) {
            throw new SQLException("Invalid JDBC URL format: " + fullUrl);
        }
        int pathStart = basePart.indexOf('/', schemeEnd + 3);
        if (pathStart < 0 || pathStart == basePart.length() - 1) {
            throw new SQLException("No database name found in JDBC URL: " + fullUrl);
        }

        String serverUrl = basePart.substring(0, pathStart + 1) + queryPart;
        String dbName = basePart.substring(pathStart + 1);

        if (!SAFE_DB_NAME.matcher(dbName).matches()) {
            throw new SQLException("Unsafe database name in JDBC URL: " + dbName);
        }

        try (Connection serverConn = DriverManager.getConnection(serverUrl, AppConfig.getDbUser(), AppConfig.getDbPassword());
             Statement st = serverConn.createStatement()) {
            st.executeUpdate("CREATE DATABASE IF NOT EXISTS `" + dbName + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        }
    }

    private static void ensureSchema(Connection conn) throws SQLException {
        String[] ddlStatements = {
            // Roles
            "CREATE TABLE IF NOT EXISTS cs_roles (" +
                "id INT PRIMARY KEY, " +
                "name VARCHAR(20) NOT NULL UNIQUE, " +
                "description VARCHAR(255) NULL" +
            ") ENGINE=InnoDB",

            // Users
            "CREATE TABLE IF NOT EXISTS cs_users (" +
                "id INT AUTO_INCREMENT PRIMARY KEY, " +
                "username VARCHAR(50) NOT NULL UNIQUE, " +
                "email VARCHAR(100) NOT NULL UNIQUE, " +
                "password_hash VARCHAR(128) NOT NULL, " +
                "password_salt VARCHAR(64) NOT NULL, " +
                "role_id INT NOT NULL DEFAULT 1, " +
                "active BOOLEAN NOT NULL DEFAULT TRUE, " +
                "failed_attempts INT NOT NULL DEFAULT 0, " +
                "locked_until TIMESTAMP NULL DEFAULT NULL, " +
                "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                "updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, " +
                "INDEX idx_users_role (role_id), " +
                "FOREIGN KEY (role_id) REFERENCES cs_roles(id)" +
            ") ENGINE=InnoDB",

            // Login attempts
            "CREATE TABLE IF NOT EXISTS cs_login_attempts (" +
                "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                "username VARCHAR(50) NOT NULL, " +
                "ip_address VARCHAR(45) DEFAULT '127.0.0.1', " +
                "succeeded BOOLEAN NOT NULL, " +
                "attempted_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                "INDEX idx_login_attempts_user (username)" +
            ") ENGINE=InnoDB",

            // System Settings
            "CREATE TABLE IF NOT EXISTS cs_system_settings (" +
                "setting_key VARCHAR(50) PRIMARY KEY, " +
                "setting_value VARCHAR(255) NOT NULL, " +
                "category VARCHAR(50) NOT NULL DEFAULT 'GENERAL', " +
                "description VARCHAR(255) NOT NULL DEFAULT '', " +
                "updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP" +
            ") ENGINE=InnoDB",

            // Incidents
            "CREATE TABLE IF NOT EXISTS cs_incidents (" +
                "id INT AUTO_INCREMENT PRIMARY KEY, " +
                "incident_code VARCHAR(30) NOT NULL UNIQUE, " +
                "title VARCHAR(200) NOT NULL, " +
                "type VARCHAR(50) NOT NULL, " +
                "description TEXT NOT NULL, " +
                "severity VARCHAR(20) NOT NULL, " +
                "risk_score INT NOT NULL DEFAULT 0, " +
                "priority VARCHAR(10) NOT NULL DEFAULT 'P3', " +
                "status VARCHAR(30) NOT NULL DEFAULT 'OPEN', " +
                "reported_by INT NOT NULL, " +
                "assigned_to INT NULL, " +
                "affected_system VARCHAR(100) NOT NULL, " +
                "observed_at TIMESTAMP NULL DEFAULT CURRENT_TIMESTAMP, " +
                "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                "updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, " +
                "resolved_at TIMESTAMP NULL DEFAULT NULL, " +
                "is_simulated BOOLEAN NOT NULL DEFAULT FALSE, " +
                "escalation_reason TEXT NULL, " +
                "root_cause TEXT NULL, " +
                "actions_taken TEXT NULL, " +
                "resolution_summary TEXT NULL, " +
                "recommendations TEXT NULL, " +
                "INDEX idx_incident_status (status), " +
                "INDEX idx_incident_severity (severity), " +
                "INDEX idx_incident_risk (risk_score), " +
                "INDEX idx_incident_reported_by (reported_by), " +
                "INDEX idx_incident_assigned_to (assigned_to), " +
                "FOREIGN KEY (reported_by) REFERENCES cs_users(id), " +
                "FOREIGN KEY (assigned_to) REFERENCES cs_users(id) ON DELETE SET NULL" +
            ") ENGINE=InnoDB",

            // Incident history
            "CREATE TABLE IF NOT EXISTS cs_incident_history (" +
                "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                "incident_id INT NOT NULL, " +
                "actor_id INT NULL, " +
                "event VARCHAR(50) NOT NULL, " +
                "description TEXT NOT NULL, " +
                "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                "INDEX idx_history_incident (incident_id), " +
                "FOREIGN KEY (incident_id) REFERENCES cs_incidents(id) ON DELETE CASCADE, " +
                "FOREIGN KEY (actor_id) REFERENCES cs_users(id) ON DELETE SET NULL" +
            ") ENGINE=InnoDB",

            // Investigation notes
            "CREATE TABLE IF NOT EXISTS cs_investigation_notes (" +
                "id INT AUTO_INCREMENT PRIMARY KEY, " +
                "incident_id INT NOT NULL, " +
                "analyst_id INT NOT NULL, " +
                "note TEXT NOT NULL, " +
                "is_internal BOOLEAN NOT NULL DEFAULT TRUE, " +
                "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                "INDEX idx_notes_incident (incident_id), " +
                "FOREIGN KEY (incident_id) REFERENCES cs_incidents(id) ON DELETE CASCADE, " +
                "FOREIGN KEY (analyst_id) REFERENCES cs_users(id)" +
            ") ENGINE=InnoDB",

            // Evidence
            "CREATE TABLE IF NOT EXISTS cs_evidence (" +
                "id INT AUTO_INCREMENT PRIMARY KEY, " +
                "incident_id INT NOT NULL, " +
                "original_filename VARCHAR(255) NOT NULL, " +
                "stored_path VARCHAR(500) NOT NULL, " +
                "description TEXT NULL, " +
                "sha256 VARCHAR(64) NOT NULL, " +
                "file_size BIGINT NOT NULL, " +
                "uploaded_by INT NOT NULL, " +
                "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                "INDEX idx_evidence_incident (incident_id), " +
                "FOREIGN KEY (incident_id) REFERENCES cs_incidents(id) ON DELETE CASCADE, " +
                "FOREIGN KEY (uploaded_by) REFERENCES cs_users(id)" +
            ") ENGINE=InnoDB",

            // Threat intelligence
            "CREATE TABLE IF NOT EXISTS cs_threat_intelligence (" +
                "id INT AUTO_INCREMENT PRIMARY KEY, " +
                "type VARCHAR(30) NOT NULL, " +
                "value VARCHAR(255) NOT NULL UNIQUE, " +
                "classification VARCHAR(30) NOT NULL, " +
                "threat_level VARCHAR(20) NOT NULL, " +
                "description TEXT NOT NULL, " +
                "source VARCHAR(100) NOT NULL DEFAULT 'Internal Database', " +
                "reference_count INT NOT NULL DEFAULT 1, " +
                "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                "updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, " +
                "INDEX idx_threat_val (value)" +
            ") ENGINE=InnoDB",

            // Indicators
            "CREATE TABLE IF NOT EXISTS cs_indicators (" +
                "id INT AUTO_INCREMENT PRIMARY KEY, " +
                "incident_id INT NOT NULL, " +
                "type VARCHAR(30) NOT NULL, " +
                "value VARCHAR(255) NOT NULL, " +
                "classification VARCHAR(30) NOT NULL, " +
                "threat_level VARCHAR(20) NOT NULL, " +
                "description TEXT NULL, " +
                "is_threat_intel_match BOOLEAN NOT NULL DEFAULT FALSE, " +
                "created_by INT NOT NULL, " +
                "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                "INDEX idx_indicator_incident (incident_id), " +
                "INDEX idx_indicator_val (value), " +
                "FOREIGN KEY (incident_id) REFERENCES cs_incidents(id) ON DELETE CASCADE, " +
                "FOREIGN KEY (created_by) REFERENCES cs_users(id)" +
            ") ENGINE=InnoDB",

            // Recommended actions checklist
            "CREATE TABLE IF NOT EXISTS cs_incident_actions (" +
                "id INT AUTO_INCREMENT PRIMARY KEY, " +
                "incident_id INT NOT NULL, " +
                "action_text VARCHAR(255) NOT NULL, " +
                "is_completed BOOLEAN NOT NULL DEFAULT FALSE, " +
                "completed_by INT NULL, " +
                "completed_at TIMESTAMP NULL DEFAULT NULL, " +
                "sort_order INT NOT NULL DEFAULT 0, " +
                "INDEX idx_actions_incident (incident_id), " +
                "FOREIGN KEY (incident_id) REFERENCES cs_incidents(id) ON DELETE CASCADE, " +
                "FOREIGN KEY (completed_by) REFERENCES cs_users(id) ON DELETE SET NULL" +
            ") ENGINE=InnoDB",

            // Notifications
            "CREATE TABLE IF NOT EXISTS cs_notifications (" +
                "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                "recipient_id INT NULL, " +
                "incident_id INT NULL, " +
                "message TEXT NOT NULL, " +
                "type VARCHAR(50) NOT NULL DEFAULT 'INFO', " +
                "is_read BOOLEAN NOT NULL DEFAULT FALSE, " +
                "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                "INDEX idx_notif_recipient (recipient_id), " +
                "INDEX idx_notif_incident (incident_id), " +
                "INDEX idx_notif_read (is_read), " +
                "FOREIGN KEY (recipient_id) REFERENCES cs_users(id) ON DELETE CASCADE, " +
                "FOREIGN KEY (incident_id) REFERENCES cs_incidents(id) ON DELETE CASCADE" +
            ") ENGINE=InnoDB",

            // Audit logs
            "CREATE TABLE IF NOT EXISTS cs_audit_logs (" +
                "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                "actor_id INT NULL, " +
                "action VARCHAR(100) NOT NULL, " +
                "entity VARCHAR(50) NOT NULL, " +
                "entity_id VARCHAR(50) NULL, " +
                "description TEXT NOT NULL, " +
                "ip_address VARCHAR(45) DEFAULT '127.0.0.1', " +
                "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                "INDEX idx_audit_actor (actor_id), " +
                "INDEX idx_audit_action (action), " +
                "INDEX idx_audit_entity (entity), " +
                "INDEX idx_audit_created (created_at), " +
                "FOREIGN KEY (actor_id) REFERENCES cs_users(id) ON DELETE SET NULL" +
            ") ENGINE=InnoDB",

            // Analyst registration requests
            "CREATE TABLE IF NOT EXISTS cs_analyst_requests (" +
                "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                "username VARCHAR(50) NOT NULL, " +
                "email VARCHAR(100) NOT NULL, " +
                "password_hash VARCHAR(128) NOT NULL, " +
                "password_salt VARCHAR(64) NOT NULL, " +
                "status VARCHAR(20) NOT NULL DEFAULT 'PENDING', " +
                "rejection_reason TEXT NULL, " +
                "reviewed_by INT NULL, " +
                "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                "reviewed_at TIMESTAMP NULL DEFAULT NULL, " +
                "INDEX idx_analyst_req_status (status), " +
                "INDEX idx_analyst_req_username (username), " +
                "FOREIGN KEY (reviewed_by) REFERENCES cs_users(id) ON DELETE SET NULL" +
            ") ENGINE=InnoDB"
        };

        try (Statement st = conn.createStatement()) {
            for (String sql : ddlStatements) {
                st.executeUpdate(sql);
            }
        }
    }

    private static void ensureRoles(Connection conn) throws SQLException {
        String sql = "INSERT IGNORE INTO cs_roles (id, name) VALUES " +
                     "(1, 'USER'), (2, 'ANALYST'), (3, 'SUPERMOD')";
        try (Statement st = conn.createStatement()) {
            st.executeUpdate(sql);
        }
    }

    private static void ensureSettings(Connection conn) throws SQLException {
        String sql = "INSERT IGNORE INTO cs_system_settings (setting_key, setting_value) VALUES " +
                     "('sla_critical_minutes', '15'), " +
                     "('sla_high_minutes', '30'), " +
                     "('sla_medium_minutes', '120'), " +
                     "('sla_low_minutes', '480'), " +
                     "('max_evidence_bytes', '20971520'), " +
                     "('lockout_threshold', '5'), " +
                     "('lockout_duration_minutes', '15')";
        try (Statement st = conn.createStatement()) {
            st.executeUpdate(sql);
        }
    }

    private static void ensureDefaultAccounts(Connection conn) throws SQLException {
        // Seed Supermod: supermod / AdminPass123!
        createUserIfMissing(conn, "supermod", "supermod@cybersentinel.soc", "AdminPass123!", 3);
        // Seed Analysts: analyst_alex / AnalystPass123!, analyst_sarah / AnalystPass123!
        createUserIfMissing(conn, "analyst_alex", "alex.rivera@cybersentinel.soc", "AnalystPass123!", 2);
        createUserIfMissing(conn, "analyst_sarah", "sarah.chen@cybersentinel.soc", "AnalystPass123!", 2);
        // Seed Users: john_user / UserPass123!, jane_user / UserPass123!
        createUserIfMissing(conn, "john_user", "john.doe@company.corp", "UserPass123!", 1);
        createUserIfMissing(conn, "jane_user", "jane.smith@company.corp", "UserPass123!", 1);
    }

    private static void createUserIfMissing(Connection conn, String username, String email, String password, int roleId) throws SQLException {
        String checkSql = "SELECT id FROM cs_users WHERE username = ?";
        try (PreparedStatement ps = conn.prepareStatement(checkSql)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return; // already exists
            }
        }

        String salt = PasswordUtil.generateSalt();
        String hash = PasswordUtil.hashPassword(password, salt);
        String insertSql = "INSERT INTO cs_users (username, email, password_hash, password_salt, role_id, active, failed_attempts) " +
                          "VALUES (?, ?, ?, ?, ?, TRUE, 0)";
        try (PreparedStatement ps = conn.prepareStatement(insertSql)) {
            ps.setString(1, username);
            ps.setString(2, email);
            ps.setString(3, hash);
            ps.setString(4, salt);
            ps.setInt(5, roleId);
            ps.executeUpdate();
        }
    }

    private static void ensureThreatIntelSeed(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM cs_threat_intelligence")) {
            if (rs.next() && rs.getInt(1) > 0) return;
        }

        String insertSql = "INSERT INTO cs_threat_intelligence (type, value, classification, threat_level, source, description) VALUES " +
            "('IP Address', '185.220.101.5', 'MALICIOUS', 'CRITICAL', 'CISA Threat Bulletin', 'Active Tor exit node associated with FIN7 ransomware campaigns'), " +
            "('Domain', 'login-security-verify-portal.com', 'MALICIOUS', 'HIGH', 'Internal Threat Feed', 'Known credential harvester spoofing Microsoft 365 login'), " +
            "('URL', 'http://update-system-patch.online/payload.exe', 'MALICIOUS', 'CRITICAL', 'VirusTotal Enterprise', 'Direct payload delivery URL for RedLine Stealer'), " +
            "('File Hash', 'a3c4f728b9911e80931238914ab282c0b65f7281099238491823901283912a3f', 'MALICIOUS', 'CRITICAL', 'Mandiant Threat Intelligence', 'Cobalt Strike 4.8 malleable C2 beacon DLL'), " +
            "('Email Address', 'finance-update-secure@outlook-cfo-alert.com', 'MALICIOUS', 'HIGH', 'Email Gateway Quarantine', 'Executive BEC spoofing campaign targeting finance staff'), " +
            "('IP Address', '91.240.118.232', 'MALICIOUS', 'CRITICAL', 'CrowdStrike Intelligence', 'LockBit 3.0 ransomware affiliate command server'), " +
            "('Domain', 'cdn-jquery-analytics.cc', 'SUSPICIOUS', 'MEDIUM', 'Emerging Threats', 'Obfuscated JavaScript web skimmer infrastructure'), " +
            "('IP Address', '8.8.8.8', 'BENIGN', 'LOW', 'Google Public DNS', 'Legitimate DNS service often probed during reachability tests')";

        try (Statement st = conn.createStatement()) {
            st.executeUpdate(insertSql);
        }
    }

    private static long getUserId(Connection conn, String username) throws SQLException {
        String sql = "SELECT id FROM cs_users WHERE username = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return rs.getLong("id");
            }
        }
        return 1L;
    }

    private static void ensureDemoIncidents(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM cs_incidents")) {
            if (rs.next() && rs.getInt(1) > 0) return;
        }

        long johnId = getUserId(conn, "john_user");
        long janeId = getUserId(conn, "jane_user");
        long alexId = getUserId(conn, "analyst_alex");
        long supermodId = getUserId(conn, "supermod");

        // Incident 1: Phishing
        long inc1 = insertDemoIncident(conn, "INC-20261024-1001",
            "Executive Impersonation Wire Fraud Phishing",
            "Phishing",
            "Executive Assistant received an urgent email purportedly from the CEO requesting an emergency $75,000 wire transfer for an acquisition. Email contained an attachment 'Wire_Instructions.pdf.exe'.",
            "HIGH", 68, "P2", "INVESTIGATING", johnId, (int) alexId, "Finance-Exchange-Mailbox", false);

        insertDemoHistory(conn, inc1, johnId, "REPORTED", "Reported by john_user via incident portal.");
        insertDemoHistory(conn, inc1, alexId, "CLAIMED", "Analyst analyst_alex claimed the incident.");
        insertDemoNote(conn, inc1, alexId, "Email header analysis confirms SPF fail and display name spoofing. Domain outlook-cfo-alert.com was registered 48 hours ago.");
        insertDemoIoc(conn, inc1, "Email Address", "finance-update-secure@outlook-cfo-alert.com", "MALICIOUS", "HIGH", alexId);

        // Incident 2: Ransomware Outbreak
        long inc2 = insertDemoIncident(conn, "INC-20261024-1002",
            "LockBit Ransomware Encryption on File Server",
            "Ransomware",
            "Users on Subnet 192.168.10.0/24 report network drives locked with README_LOCKBIT.txt left in directories. Volume Shadow Copies deleted via vssadmin.",
            "CRITICAL", 92, "P1", "CONTAINED", janeId, (int) alexId, "Corp-FileServer-Prod", false);

        insertDemoHistory(conn, inc2, janeId, "REPORTED", "Reported by jane_user after noticing locked spreadsheets.");
        insertDemoHistory(conn, inc2, alexId, "CLAIMED", "Analyst analyst_alex assigned.");
        insertDemoHistory(conn, inc2, alexId, "CONTAINED", "Isolated Subnet 10.0/24 at core firewall switch. Ransomware spread halted.");
        insertDemoNote(conn, inc2, alexId, "Network port 445 SMB blocked. Forensic memory dump captured from FileSrv-01.");
        insertDemoIoc(conn, inc2, "IP Address", "91.240.118.232", "MALICIOUS", "CRITICAL", alexId);

        // Incident 3: Cobalt Strike Beacon
        long inc3 = insertDemoIncident(conn, "INC-20261024-1003",
            "Cobalt Strike Beacon Ingress on Engineering Laptop",
            "Malware",
            "Endpoint EDR detected anomalous injection into svchost.exe communicating with known command-and-control server at 185.220.101.5.",
            "CRITICAL", 84, "P1", "OPEN", johnId, null, "Dev-Laptop-WS-09", false);

        insertDemoHistory(conn, inc3, johnId, "REPORTED", "Automated alert triggered from Defender EDR.");
        insertDemoIoc(conn, inc3, "IP Address", "185.220.101.5", "MALICIOUS", "CRITICAL", alexId);
        insertDemoIoc(conn, inc3, "File Hash", "a3c4f728b9911e80931238914ab282c0b65f7281099238491823901283912a3f", "MALICIOUS", "CRITICAL", alexId);

        // Incident 4: Account Compromise (Resolved)
        long inc4 = insertDemoIncident(conn, "INC-20261024-1004",
            "Suspicious Off-Hours VPN Authentication",
            "Account Compromise",
            "User account authenticated via SSL-VPN from unknown IP in Bucharest at 03:20 AM with 14 failed attempts prior.",
            "MEDIUM", 42, "P3", "RESOLVED", janeId, (int) supermodId, "Fortinet-VPN-Gateway", false);

        insertDemoHistory(conn, inc4, janeId, "REPORTED", "Reported by jane_user.");
        insertDemoHistory(conn, inc4, supermodId, "CLAIMED", "Claimed by supermod.");
        insertDemoHistory(conn, inc4, supermodId, "RESOLVED", "Compromised credential revoked and MFA hardware token re-enrolled.");
        insertDemoNote(conn, inc4, supermodId, "User confirmed they did not initiate this login session. Password reset and sessions killed.");

        // Update resolution columns for inc4
        String updateRes = "UPDATE cs_incidents SET root_cause = 'Password spray attack against legacy external VPN portal', " +
            "actions_taken = 'Killed active VPN tunnel, forced credential reset, enforced FIDO2 MFA requirement', " +
            "resolution_summary = 'Your account has been secured and MFA re-enabled. No internal lateral movement observed.', " +
            "recommendations = 'Ensure you do not reuse work passwords across external personal websites.', " +
            "resolved_at = CURRENT_TIMESTAMP WHERE id = ?";
        try (PreparedStatement ps = conn.prepareStatement(updateRes)) {
            ps.setLong(1, inc4);
            ps.executeUpdate();
        }
    }

    private static long insertDemoIncident(Connection conn, String code, String title, String type, String desc,
                                           String sev, int risk, String priority, String status,
                                           long reportedBy, Integer assignedTo, String system, boolean sim) throws SQLException {
        String sql = "INSERT INTO cs_incidents (incident_code, title, type, description, severity, risk_score, " +
                     "priority, status, reported_by, assigned_to, affected_system, is_simulated, observed_at) " +
                     "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP)";
        try (PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, code);
            ps.setString(2, title);
            ps.setString(3, type);
            ps.setString(4, desc);
            ps.setString(5, sev);
            ps.setInt(6, risk);
            ps.setString(7, priority);
            ps.setString(8, status);
            ps.setLong(9, reportedBy);
            if (assignedTo != null && assignedTo > 0) {
                ps.setLong(10, assignedTo);
            } else {
                ps.setNull(10, Types.BIGINT);
            }
            ps.setString(11, system);
            ps.setBoolean(12, sim);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                if (rs.next()) return rs.getLong(1);
            }
        }
        return -1;
    }

    private static void insertDemoHistory(Connection conn, long incId, long actorId, String event, String desc) throws SQLException {
        String sql = "INSERT INTO cs_incident_history (incident_id, actor_id, event, description) VALUES (?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, incId);
            ps.setLong(2, actorId);
            ps.setString(3, event);
            ps.setString(4, desc);
            ps.executeUpdate();
        }
    }

    private static void insertDemoNote(Connection conn, long incId, long analystId, String note) throws SQLException {
        String sql = "INSERT INTO cs_investigation_notes (incident_id, analyst_id, note) VALUES (?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, incId);
            ps.setLong(2, analystId);
            ps.setString(3, note);
            ps.executeUpdate();
        }
    }

    private static void insertDemoIoc(Connection conn, long incId, String type, String value, String classif, String threat, long createdBy) throws SQLException {
        String sql = "INSERT INTO cs_indicators (incident_id, type, value, classification, threat_level, created_by) VALUES (?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, incId);
            ps.setString(2, type);
            ps.setString(3, value);
            ps.setString(4, classif);
            ps.setString(5, threat);
            ps.setLong(6, createdBy);
            ps.executeUpdate();
        }
    }
}
