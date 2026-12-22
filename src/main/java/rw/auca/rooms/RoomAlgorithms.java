package rw.auca.rooms;

import java.util.*;

public final class RoomAlgorithms {
    private RoomAlgorithms() {}
    // HashMap construction: O(n) time, O(n) extra space; lookup O(1) average time.
    public static Map<Integer, String> roomIndex(List<Map<String, Object>> rooms) {
        Map<Integer, String> result = new HashMap<>();
        for (Map<String, Object> room : rooms)
            result.put(((Number) room.get("id")).intValue(), String.valueOf(room.get("room_number")));
        return result;
    }
    // FIFO task dispatch: O(n) construction and O(n) space; poll() is O(1).
    public static Queue<Integer> cleaningQueue(List<Map<String, Object>> tasks) {
        Queue<Integer> queue = new ArrayDeque<>();
        for (Map<String, Object> task : tasks)
            if ("CLEANING".equals(task.get("task_type")) && "OPEN".equals(task.get("status")))
                queue.add(((Number) task.get("id")).intValue());
        return queue;
    }
}
