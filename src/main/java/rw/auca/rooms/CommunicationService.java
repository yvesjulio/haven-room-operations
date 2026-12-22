package rw.auca.rooms;

import java.sql.*;
import java.util.*;

/** Internal messaging and rule-based assistant. All SQL uses prepared statements. */
public class CommunicationService {
    private List<Map<String,Object>> rows(ResultSet rs) throws SQLException {
        List<Map<String,Object>> result = new ArrayList<>();
        ResultSetMetaData md = rs.getMetaData();
        while (rs.next()) {
            Map<String,Object> item = new LinkedHashMap<>();
            for (int i=1;i<=md.getColumnCount();i++)
                item.put(md.getColumnLabel(i).toLowerCase(Locale.ROOT),rs.getObject(i));
            result.add(item);
        }
        return result;
    }
    public List<Map<String,Object>> staff() throws Exception {
        try(Connection c=Database.open(); PreparedStatement p=c.prepareStatement(
            "SELECT id,display_name,role FROM app_users WHERE active=1 ORDER BY display_name");
            ResultSet rs=p.executeQuery()) { return rows(rs); }
    }
    public List<Map<String,Object>> messages(int currentUserId) throws Exception {
        String sql="SELECT m.id,m.sender_id,m.recipient_id,s.display_name sender_name,"+
            "r.display_name recipient_name,m.message_text,TO_CHAR(m.created_at,'YYYY-MM-DD HH24:MI') created_at " +
            "FROM staff_messages m JOIN app_users s ON s.id=m.sender_id " +
            "JOIN app_users r ON r.id=m.recipient_id " +
            "WHERE m.sender_id=? OR m.recipient_id=? ORDER BY m.created_at DESC,m.id DESC FETCH FIRST 100 ROWS ONLY";
        try(Connection c=Database.open(); PreparedStatement p=c.prepareStatement(sql)) {
            p.setInt(1,currentUserId);p.setInt(2,currentUserId);
            try(ResultSet rs=p.executeQuery()) {return rows(rs);}
        }
    }
    public void sendMessage(int senderId,int recipientId,String text) throws Exception {
        if(text==null || text.isBlank() || text.length()>1000)
            throw new RoomService.RuleException("Message must contain 1 to 1000 characters");
        if(senderId==recipientId)throw new RoomService.RuleException("Choose another staff member");
        try(Connection c=Database.open()) {
            try(PreparedStatement check=c.prepareStatement("SELECT COUNT(*) FROM app_users WHERE id=? AND active=1")) {
                check.setInt(1,recipientId);
                try(ResultSet rs=check.executeQuery()) {rs.next();if(rs.getInt(1)==0)throw new RoomService.RuleException("Recipient not found or inactive");}
            }
            try(PreparedStatement p=c.prepareStatement("INSERT INTO staff_messages(sender_id,recipient_id,message_text) VALUES(?,?,?)")) {
                p.setInt(1,senderId);p.setInt(2,recipientId);p.setString(3,text.trim());p.executeUpdate();
            }
        }
    }
    public int sendMessageToAll(int senderId,String text) throws Exception {
        if(text==null || text.isBlank() || text.length()>1000)
            throw new RoomService.RuleException("Message must contain 1 to 1000 characters");
        try(Connection c=Database.open()) {
            c.setAutoCommit(false);
            try(PreparedStatement p=c.prepareStatement(
                "INSERT INTO staff_messages(sender_id,recipient_id,message_text) " +
                "SELECT ?, id, ? FROM app_users WHERE active=1 AND id<>?")) {
                p.setInt(1,senderId);
                p.setString(2,text.trim());
                p.setInt(3,senderId);
                int recipients=p.executeUpdate();
                if(recipients==0) {
                    c.rollback();
                    throw new RoomService.RuleException("There are no other active staff members to message");
                }
                c.commit();
                return recipients;
            } catch(Exception e) {
                c.rollback();
                throw e;
            }
        }
    }
    private long count(String sql) throws Exception {
        try(Connection c=Database.open();PreparedStatement p=c.prepareStatement(sql);ResultSet rs=p.executeQuery()) {
            rs.next();return rs.getLong(1);
        }
    }
    private boolean mentions(String question,String... phrases) {
        return Arrays.stream(phrases).anyMatch(question::contains);
    }
    /** Deterministic assistant: no external AI, no access to private messages. */
    public String assistant(String question,String role) throws Exception {
        String rawQuestion=question==null?"":question.trim();
        if(rawQuestion.length()>500)throw new RoomService.RuleException("Question is too long");
        String q=rawQuestion.toLowerCase(Locale.ROOT)
            .replaceAll("[^\\p{L}\\p{N}]+"," ").trim().replaceAll("\\s+"," ");
        if(q.isBlank())return "Ask me about rooms, reservations, work orders, staff, messages, or how to use Haven.";
        if(q.equals("hi") || mentions(q,"hello","hi ","hey","good morning","good afternoon","good evening"))
            return "Hello! I can help with room status, reservations, work orders, staff roles, and messages. What would you like to know?";
        if(mentions(q,"what can you do","what do you do","your features","your capabilities","help","how do i use","how to use"))
            return "I can give live counts for rooms, reservations, and work orders, explain staff responsibilities and workflows, and show you how to use Rooms, Reservations, Work orders, Staff accounts, Activity log, and Messages.";
        if(mentions(q,"all stats","all statistic","overall statistic","full statistic","full summary","system summary","program summary","whole program") ||
            (mentions(q,"all","whole","entire","complete") && mentions(q,"stat","summary","overview")))
            return "Haven live statistics: Rooms: "+count("SELECT COUNT(*) FROM rooms")+" total ("+
                count("SELECT COUNT(*) FROM rooms WHERE status='AVAILABLE'")+" available, "+
                count("SELECT COUNT(*) FROM rooms WHERE status='RESERVED'")+" reserved, "+
                count("SELECT COUNT(*) FROM rooms WHERE status='OCCUPIED'")+" occupied, "+
                count("SELECT COUNT(*) FROM rooms WHERE status='CLEANING'")+" cleaning, "+
                count("SELECT COUNT(*) FROM rooms WHERE status='INSPECTION'")+" awaiting inspection, "+
                count("SELECT COUNT(*) FROM rooms WHERE status='MAINTENANCE'")+" under maintenance). Reservations: "+
                count("SELECT COUNT(*) FROM bookings WHERE status='RESERVED'")+" reserved, "+
                count("SELECT COUNT(*) FROM bookings WHERE status='CHECKED_IN'")+" checked in, "+
                count("SELECT COUNT(*) FROM bookings WHERE status='COMPLETED'")+" completed, "+
                count("SELECT COUNT(*) FROM bookings WHERE status='CANCELLED'")+" cancelled. Work orders: "+
                count("SELECT COUNT(*) FROM work_tasks WHERE status<>'DONE'")+" open/in progress ("+
                count("SELECT COUNT(*) FROM work_tasks WHERE task_type='CLEANING' AND status<>'DONE'")+" cleaning, "+
                count("SELECT COUNT(*) FROM work_tasks WHERE task_type='INSPECTION' AND status<>'DONE'")+" inspection, "+
                count("SELECT COUNT(*) FROM work_tasks WHERE task_type='MAINTENANCE' AND status<>'DONE'")+" maintenance), "+
                count("SELECT COUNT(*) FROM work_tasks WHERE status='DONE'")+" completed. Active staff: "+
                count("SELECT COUNT(*) FROM app_users WHERE active=1")+".";

        boolean asksAboutRooms=mentions(q,"room","rooms","inventory","accommodation");
        if(asksAboutRooms && mentions(q,"available","vacant","ready","free"))
            return "Available rooms: "+count("SELECT COUNT(*) FROM rooms WHERE status='AVAILABLE'")+". Open Rooms to see room numbers and details.";
        if(asksAboutRooms && mentions(q,"occupied","checked in","in use"))
            return "Occupied rooms: "+count("SELECT COUNT(*) FROM rooms WHERE status='OCCUPIED'")+". Open Rooms for the current room list.";
        if(asksAboutRooms && mentions(q,"reserved","reservation","booked"))
            return "Rooms currently marked reserved: "+count("SELECT COUNT(*) FROM rooms WHERE status='RESERVED'")+". For booking dates and guests, open Reservations.";
        if(asksAboutRooms && mentions(q,"cleaning","being cleaned","dirty"))
            return "Rooms currently in cleaning: "+count("SELECT COUNT(*) FROM rooms WHERE status='CLEANING'")+". Housekeeping completes cleaning before inspection.";
        if(asksAboutRooms && mentions(q,"inspection","inspecting","awaiting approval"))
            return "Rooms awaiting inspection: "+count("SELECT COUNT(*) FROM rooms WHERE status='INSPECTION'")+". An Inspector must pass the inspection before a room becomes available.";
        if(asksAboutRooms && mentions(q,"maintenance","repair","broken","out of order"))
            return "Rooms currently under maintenance: "+count("SELECT COUNT(*) FROM rooms WHERE status='MAINTENANCE'")+". Open Work orders for repair tasks.";
        if(asksAboutRooms && mentions(q,"how many","total","number of","list","show","details","types","rates","price","cost"))
            return "Total rooms: "+count("SELECT COUNT(*) FROM rooms")+". Open Rooms to see room numbers, types, rates, and current status.";
        if(asksAboutRooms && mentions(q,"add","create","new"))
            return "An Admin can open Rooms, enter the room number, type, and nightly rate, then select Add room.";

        if(mentions(q,"cleaning task","cleaning tasks","housekeeping","clean a room","cleaning work"))
            return "Open cleaning work orders: "+count("SELECT COUNT(*) FROM work_tasks WHERE task_type='CLEANING' AND status<>'DONE'")+". Housekeeping completes cleaning; the room then needs inspection.";
        if(mentions(q,"who cleans","who does cleaning","who handles cleaning","housekeeper"))
            return "Housekeeping staff complete cleaning work orders. After cleaning, an Inspector must approve the room before it becomes available.";
        if(mentions(q,"inspection task","inspection tasks","inspect a room","inspector","pass inspection","fail inspection"))
            return "Open inspection work orders: "+count("SELECT COUNT(*) FROM work_tasks WHERE task_type='INSPECTION' AND status<>'DONE'")+". Inspectors can pass a room to make it available or fail it to send it back for cleaning.";
        if(mentions(q,"maintenance task","maintenance tasks","repair task","repair tasks","technician","fix a room"))
            return "Open maintenance work orders: "+count("SELECT COUNT(*) FROM work_tasks WHERE task_type='MAINTENANCE' AND status<>'DONE'")+". Admin or Manager can assign these to a Technician.";
        if(mentions(q,"who repairs","who does repairs","who handles repairs","who fixes"))
            return "Technicians complete repair work orders. Admin or Manager can assign maintenance tasks to a Technician.";
        if(mentions(q,"unassigned","not assigned","without an assignee"))
            return "Unassigned open work orders: "+count("SELECT COUNT(*) FROM work_tasks WHERE status<>'DONE' AND assigned_to IS NULL")+". Admin or Manager can assign each task to a staff member with the matching role.";
        if(mentions(q,"work order","work orders","task","tasks","job","jobs"))
            return "Open work orders: "+count("SELECT COUNT(*) FROM work_tasks WHERE status<>'DONE'")+". Open Work orders to review tasks, assignments, and status.";
        if(mentions(q,"assign","assignment","who should do","give this task"))
            return "Admin or Manager can open Work orders and select Assign. Choose a staff member whose role matches the task: Housekeeping for cleaning, Inspector for inspection, or Technician for maintenance.";

        if(mentions(q,"reservation","reservations","booking","bookings","book a room","reserve a room")) {
            if(mentions(q,"how many","count","number of","active","current"))
                return "Active reservations: "+count("SELECT COUNT(*) FROM bookings WHERE status IN ('RESERVED','CHECKED_IN')")+". Open Reservations to review guest names and dates.";
            if(mentions(q,"check in","checkin","arrive"))
                return "Reception or Admin can open Reservations and select Check in for a reserved booking.";
            if(mentions(q,"check out","checkout","departure"))
                return "Reception or Admin can open Reservations and select Check out for a checked-in guest. Checkout creates a cleaning work order.";
            if(mentions(q,"cancel","cancellation"))
                return "Reception or Admin can open Reservations and select Cancel on a reserved booking.";
            if(mentions(q,"overlap","same dates","double book","availability","available"))
                return "Open Reservations, choose a room and enter check-in and check-out dates. Haven rejects overlapping reservations for the same room.";
            if(mentions(q,"how","create","make","add","new"))
                return "Reception or Admin can open Reservations, select a room, enter guest details and dates, then select Reserve room.";
            return "Active reservations: "+count("SELECT COUNT(*) FROM bookings WHERE status IN ('RESERVED','CHECKED_IN')")+". Reception handles booking, check-in, checkout, and cancellation.";
        }

        if(mentions(q,"message","messages","chat with staff","contact a colleague","send a note"))
            return "Open Messages, choose an employee, write your message, and select Send message. Messages are private to their sender and recipient and remain stored in Oracle.";
        if(mentions(q,"staff","employee","employees","user account","user accounts","team member","team members")) {
            if(mentions(q,"how many","count","number of","active"))
                return "Active staff accounts: "+count("SELECT COUNT(*) FROM app_users WHERE active=1")+". Admin or Manager can view the staff directory.";
            if(mentions(q,"add","create","new account","register"))
                return "An Admin can open Staff accounts, enter a username, name, role, and temporary password, then select Create account.";
            return "An Admin can open Staff accounts to view the directory and create accounts. Manager monitors and assigns work; staff roles determine which tasks each person can complete.";
        }
        if(mentions(q,"role","roles","permission","permissions","who can","responsibilit"))
            return "Admin manages rooms and staff; Reception handles reservations and guest check-in/out; Housekeeping completes cleaning; Inspector approves room readiness; Technician handles repairs; Manager monitors and assigns work.";
        if(mentions(q,"status flow","room lifecycle","workflow","what happens after cleaning","after checkout"))
            return "Room workflow: Available → Reserved → Occupied → Cleaning → Inspection → Available. A failed inspection returns the room to Cleaning; repairs also require inspection before the room is available.";
        if(mentions(q,"activity log","audit","recent changes","who changed"))
            return "Admin and Manager can open Activity log to review recent recorded actions.";
        if(mentions(q,"login","sign in","password","forgot password","account locked"))
            return "Sign in with your staff username and password. Ask your Admin to confirm your account is active if you cannot sign in; Haven does not currently have self-service password reset.";
        if(mentions(q,"admin", "manager", "reception", "housekeeping", "inspector", "technician"))
            return "Admin manages rooms and staff; Reception handles guests; Housekeeping cleans; Inspector checks readiness; Technician repairs; Manager assigns and monitors tasks.";
        return "I couldn't match that question to a Haven topic yet. Try asking about available rooms, room status, reservations, check-in/out, cleaning, inspections, maintenance, task assignment, staff roles, or messages.";
    }
}
