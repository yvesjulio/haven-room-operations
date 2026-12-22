package rw.auca.rooms;

import java.sql.*;
import java.time.LocalDate;
import java.util.*;

public class RoomService {
    public record User(int id, String username, String name, String role) {}
    public static class RuleException extends Exception {
        public RuleException(String message) { super(message); }
    }

    public void bootstrapAdmin() throws Exception {
        String password = System.getenv("ADMIN_PASSWORD");
        try (Connection c = Database.open(); Statement s = c.createStatement();
             ResultSet r = s.executeQuery("SELECT COUNT(*) FROM app_users")) {
            r.next();
            if (r.getInt(1) == 0) {
                if (password == null || password.length() < 10) {
                    throw new RuleException("Set ADMIN_PASSWORD (at least 10 characters) for first startup.");
                }
                try (PreparedStatement p = c.prepareStatement(
                        "INSERT INTO app_users(username,display_name,role,password_hash) VALUES('admin','System Administrator','ADMIN',?)")) {
                    p.setString(1, PasswordUtil.hash(password));
                    p.executeUpdate();
                }
                System.out.println("Created initial admin user: admin (change ADMIN_PASSWORD after first setup)");
            }
        }
    }

    public User login(String username, String password) throws Exception {
        try (Connection c = Database.open(); PreparedStatement p = c.prepareStatement(
                "SELECT id,username,display_name,role,password_hash FROM app_users WHERE username=? AND active=1")) {
            p.setString(1, username);
            try (ResultSet r = p.executeQuery()) {
                if (r.next() && PasswordUtil.verify(password, r.getString(5))) {
                    return new User(r.getInt(1), r.getString(2), r.getString(3), r.getString(4));
                }
                throw new RuleException("Invalid username or password");
            }
        }
    }

    public List<Map<String, Object>> list(String table) throws Exception {
        String query = switch (table) {
            case "rooms" -> "SELECT id,room_number,room_type,nightly_rate,status FROM rooms ORDER BY room_number";
            case "bookings" -> "SELECT b.id,b.room_id,r.room_number,b.guest_name,b.guest_phone,TO_CHAR(b.check_in,'YYYY-MM-DD') check_in,TO_CHAR(b.check_out,'YYYY-MM-DD') check_out,b.status FROM bookings b JOIN rooms r ON r.id=b.room_id ORDER BY b.id DESC";
            case "tasks" -> "SELECT t.id,t.room_id,r.room_number,t.task_type,t.description,t.status,t.assigned_to,u.display_name assigned_name FROM work_tasks t JOIN rooms r ON r.id=t.room_id LEFT JOIN app_users u ON u.id=t.assigned_to ORDER BY t.id DESC";
            case "users" -> "SELECT id,username,display_name,role,active FROM app_users ORDER BY id";
            case "audit" -> "SELECT id,action,details,TO_CHAR(created_at,'YYYY-MM-DD HH24:MI') created_at FROM audit_log ORDER BY id DESC FETCH FIRST 100 ROWS ONLY";
            default -> throw new RuleException("Unknown resource");
        };
        try (Connection c = Database.open(); Statement s = c.createStatement(); ResultSet r = s.executeQuery(query)) {
            return rows(r);
        }
    }

    private List<Map<String, Object>> rows(ResultSet r) throws SQLException {
        List<Map<String, Object>> result = new ArrayList<>();
        ResultSetMetaData metadata = r.getMetaData();
        while (r.next()) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (int i = 1; i <= metadata.getColumnCount(); i++) {
                row.put(metadata.getColumnLabel(i).toLowerCase(), r.getObject(i));
            }
            result.add(row);
        }
        return result;
    }

    public void addUser(String username, String name, String role, String password) throws Exception {
        if (!Set.of("ADMIN", "RECEPTION", "HOUSEKEEPING", "INSPECTOR", "TECHNICIAN", "MANAGER").contains(role)) {
            throw new RuleException("Invalid role");
        }
        if (username.isBlank() || name.isBlank() || password.length() < 10) {
            throw new RuleException("Enter a username, name and password of at least 10 characters");
        }
        try (Connection c = Database.open(); PreparedStatement p = c.prepareStatement(
                "INSERT INTO app_users(username,display_name,role,password_hash) VALUES(?,?,?,?)")) {
            p.setString(1, username);
            p.setString(2, name);
            p.setString(3, role);
            p.setString(4, PasswordUtil.hash(password));
            p.executeUpdate();
        }
    }

    public void addRoom(String number, String type, double rate) throws Exception {
        if (number.isBlank() || type.isBlank() || rate < 0 || !Double.isFinite(rate)) {
            throw new RuleException("Enter valid room details");
        }
        try (Connection c = Database.open(); PreparedStatement p = c.prepareStatement(
                "INSERT INTO rooms(room_number,room_type,nightly_rate) VALUES(?,?,?)")) {
            p.setString(1, number);
            p.setString(2, type);
            p.setDouble(3, rate);
            p.executeUpdate();
        }
    }

    private String lockRoom(Connection c, int roomId) throws Exception {
        try (PreparedStatement p = c.prepareStatement("SELECT status FROM rooms WHERE id=? FOR UPDATE")) {
            p.setInt(1, roomId);
            try (ResultSet r = p.executeQuery()) {
                if (!r.next()) throw new RuleException("Room not found");
                return r.getString(1);
            }
        }
    }

    private void status(Connection c, int roomId, String state) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("UPDATE rooms SET status=? WHERE id=?")) {
            p.setString(1, state);
            p.setInt(2, roomId);
            p.executeUpdate();
        }
    }

    private void task(Connection c, int roomId, String type, String description, int userId) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(
                "INSERT INTO work_tasks(room_id,task_type,description,created_by) VALUES(?,?,?,?)")) {
            p.setInt(1, roomId);
            p.setString(2, type);
            p.setString(3, description);
            p.setInt(4, userId);
            p.executeUpdate();
        }
    }

    private void audit(Connection c, int userId, String action, String detail) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(
                "INSERT INTO audit_log(actor_id,action,details) VALUES(?,?,?)")) {
            p.setInt(1, userId);
            p.setString(2, action);
            p.setString(3, detail);
            p.executeUpdate();
        }
    }

    public void reserve(int roomId, String guest, String phone, String from, String to, int userId) throws Exception {
        LocalDate checkIn;
        LocalDate checkOut;
        try {
            checkIn = LocalDate.parse(from);
            checkOut = LocalDate.parse(to);
        } catch (Exception e) {
            throw new RuleException("Use valid dates (YYYY-MM-DD)");
        }
        if (!checkOut.isAfter(checkIn) || guest.isBlank()) {
            throw new RuleException("Guest name and check-out after check-in are required");
        }
        try (Connection c = Database.open()) {
            c.setAutoCommit(false);
            try {
                String state = lockRoom(c, roomId);
                if (!state.equals("AVAILABLE") && !state.equals("RESERVED")) {
                    throw new RuleException("Room is not ready for reservation");
                }
                try (PreparedStatement p = c.prepareStatement(
                        "SELECT COUNT(*) FROM bookings WHERE room_id=? AND status IN ('RESERVED','CHECKED_IN') AND check_in < ? AND check_out > ?")) {
                    p.setInt(1, roomId);
                    p.setDate(2, java.sql.Date.valueOf(checkOut));
                    p.setDate(3, java.sql.Date.valueOf(checkIn));
                    try (ResultSet r = p.executeQuery()) {
                        r.next();
                        if (r.getInt(1) > 0) throw new RuleException("This room already has a booking for those dates");
                    }
                }
                try (PreparedStatement p = c.prepareStatement(
                        "INSERT INTO bookings(room_id,guest_name,guest_phone,check_in,check_out,created_by) VALUES(?,?,?,?,?,?)")) {
                    p.setInt(1, roomId);
                    p.setString(2, guest);
                    p.setString(3, phone);
                    p.setDate(4, java.sql.Date.valueOf(checkIn));
                    p.setDate(5, java.sql.Date.valueOf(checkOut));
                    p.setInt(6, userId);
                    p.executeUpdate();
                }
                status(c, roomId, "RESERVED");
                audit(c, userId, "BOOKING_CREATED", "Room " + roomId + " guest " + guest);
                c.commit();
            } catch (Exception e) {
                c.rollback();
                throw e;
            }
        }
    }

    public void bookingAction(int bookingId, String action, int userId) throws Exception {
        try (Connection c = Database.open()) {
            c.setAutoCommit(false);
            try {
                int roomId;
                String current;
                try (PreparedStatement p = c.prepareStatement("SELECT room_id,status FROM bookings WHERE id=? FOR UPDATE")) {
                    p.setInt(1, bookingId);
                    try (ResultSet r = p.executeQuery()) {
                        if (!r.next()) throw new RuleException("Booking not found");
                        roomId = r.getInt(1);
                        current = r.getString(2);
                    }
                }
                String roomState = lockRoom(c, roomId);
                String next;
                switch (action) {
                    case "checkin" -> {
                        if (!current.equals("RESERVED") || !roomState.equals("RESERVED")) throw new RuleException("Booking/room is not ready for check-in");
                        next = "CHECKED_IN";
                        status(c, roomId, "OCCUPIED");
                    }
                    case "checkout" -> {
                        if (!current.equals("CHECKED_IN") || !roomState.equals("OCCUPIED")) throw new RuleException("Guest must be checked in first");
                        next = "COMPLETED";
                        status(c, roomId, "CLEANING");
                        task(c, roomId, "CLEANING", "Clean after guest checkout", userId);
                    }
                    case "cancel" -> {
                        if (!current.equals("RESERVED")) throw new RuleException("Only reserved bookings can be cancelled");
                        next = "CANCELLED";
                        try (PreparedStatement p = c.prepareStatement(
                                "SELECT COUNT(*) FROM bookings WHERE room_id=? AND id<>? AND status='RESERVED'")) {
                            p.setInt(1, roomId);
                            p.setInt(2, bookingId);
                            try (ResultSet r = p.executeQuery()) {
                                r.next();
                                if (r.getInt(1) == 0 && roomState.equals("RESERVED")) status(c, roomId, "AVAILABLE");
                            }
                        }
                    }
                    default -> throw new RuleException("Unknown booking action");
                }
                try (PreparedStatement p = c.prepareStatement("UPDATE bookings SET status=? WHERE id=?")) {
                    p.setString(1, next);
                    p.setInt(2, bookingId);
                    p.executeUpdate();
                }
                audit(c, userId, "BOOKING_" + action.toUpperCase(), "Booking " + bookingId);
                c.commit();
            } catch (Exception e) {
                c.rollback();
                throw e;
            }
        }
    }

    public void reportMaintenance(int roomId, String description, int userId) throws Exception {
        if (description.isBlank()) throw new RuleException("Describe the problem");
        try (Connection c = Database.open()) {
            c.setAutoCommit(false);
            try {
                String state = lockRoom(c, roomId);
                if (state.equals("OCCUPIED")) throw new RuleException("Check out guest before taking room out of service");
                if (state.equals("MAINTENANCE")) throw new RuleException("Room is already in maintenance");
                status(c, roomId, "MAINTENANCE");
                task(c, roomId, "MAINTENANCE", description, userId);
                audit(c, userId, "MAINTENANCE_REPORTED", "Room " + roomId);
                c.commit();
            } catch (Exception e) {
                c.rollback();
                throw e;
            }
        }
    }

    public void completeTask(int taskId, int userId, String role) throws Exception {
        try (Connection c = Database.open()) {
            c.setAutoCommit(false);
            try {
                int roomId;
                String type;
                String current;
                Integer assigned;
                try (PreparedStatement p = c.prepareStatement(
                        "SELECT room_id,task_type,status,assigned_to FROM work_tasks WHERE id=? FOR UPDATE")) {
                    p.setInt(1, taskId);
                    try (ResultSet r = p.executeQuery()) {
                        if (!r.next()) throw new RuleException("Task not found");
                        roomId = r.getInt(1);
                        type = r.getString(2);
                        current = r.getString(3);
                        Number staff = (Number) r.getObject(4);
                        assigned = staff == null ? null : staff.intValue();
                    }
                }
                if (current.equals("DONE")) throw new RuleException("Task already completed");
                if (assigned != null && assigned != userId && !role.equals("ADMIN")) {
                    throw new RuleException("This task is assigned to another staff member");
                }
                String requiredRole = switch (type) {
                    case "CLEANING" -> "HOUSEKEEPING";
                    case "INSPECTION" -> "INSPECTOR";
                    default -> "TECHNICIAN";
                };
                if (!role.equals(requiredRole) && !role.equals("ADMIN")) throw new RuleException("This task belongs to " + requiredRole);
                String state = lockRoom(c, roomId);
                String expected = switch (type) {
                    case "CLEANING" -> "CLEANING";
                    case "INSPECTION" -> "INSPECTION";
                    default -> "MAINTENANCE";
                };
                if (!state.equals(expected)) throw new RuleException("Room is not in the expected " + expected + " state");
                try (PreparedStatement p = c.prepareStatement(
                        "UPDATE work_tasks SET status='DONE',completed_at=SYSTIMESTAMP,assigned_to=COALESCE(assigned_to,?) WHERE id=?")) {
                    p.setInt(1, userId);
                    p.setInt(2, taskId);
                    p.executeUpdate();
                }
                if (type.equals("CLEANING")) {
                    status(c, roomId, "INSPECTION");
                    task(c, roomId, "INSPECTION", "Inspect after cleaning", userId);
                } else if (type.equals("MAINTENANCE")) {
                    status(c, roomId, "INSPECTION");
                    task(c, roomId, "INSPECTION", "Inspect after repair", userId);
                } else {
                    status(c, roomId, "AVAILABLE");
                }
                audit(c, userId, "TASK_COMPLETED", "Task " + taskId + " / " + type);
                c.commit();
            } catch (Exception e) {
                c.rollback();
                throw e;
            }
        }
    }

    public void failInspection(int taskId, int userId, String note) throws Exception {
        if (note.isBlank()) throw new RuleException("Enter why inspection failed");
        try (Connection c = Database.open()) {
            c.setAutoCommit(false);
            try {
                int roomId;
                try (PreparedStatement p = c.prepareStatement(
                        "SELECT room_id FROM work_tasks WHERE id=? AND task_type='INSPECTION' AND status<>'DONE' FOR UPDATE")) {
                    p.setInt(1, taskId);
                    try (ResultSet r = p.executeQuery()) {
                        if (!r.next()) throw new RuleException("Open inspection not found");
                        roomId = r.getInt(1);
                    }
                }
                if (!lockRoom(c, roomId).equals("INSPECTION")) throw new RuleException("Room not under inspection");
                try (PreparedStatement p = c.prepareStatement(
                        "UPDATE work_tasks SET status='DONE',completed_at=SYSTIMESTAMP,assigned_to=? WHERE id=?")) {
                    p.setInt(1, userId);
                    p.setInt(2, taskId);
                    p.executeUpdate();
                }
                status(c, roomId, "CLEANING");
                task(c, roomId, "CLEANING", "Inspection failed: " + note, userId);
                audit(c, userId, "INSPECTION_FAILED", "Room " + roomId);
                c.commit();
            } catch (Exception e) {
                c.rollback();
                throw e;
            }
        }
    }

    public void assignTask(int taskId, int staffId) throws Exception {
        try (Connection c = Database.open(); PreparedStatement p = c.prepareStatement(
                "UPDATE work_tasks t SET assigned_to=? WHERE id=? AND status<>'DONE' AND EXISTS(SELECT 1 FROM app_users u WHERE u.id=? AND u.active=1 AND u.role=CASE t.task_type WHEN 'CLEANING' THEN 'HOUSEKEEPING' WHEN 'INSPECTION' THEN 'INSPECTOR' ELSE 'TECHNICIAN' END)")) {
            p.setInt(1, staffId);
            p.setInt(2, taskId);
            p.setInt(3, staffId);
            if (p.executeUpdate() == 0) throw new RuleException("Task not open or staff role does not match");
        }
    }
}
