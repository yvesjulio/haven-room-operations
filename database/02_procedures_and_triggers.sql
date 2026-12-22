-- Run after 01_schema_and_data.sql while connected as ROOM_APP.
CREATE OR REPLACE PROCEDURE record_room_audit (
 p_actor_id IN NUMBER, p_action IN VARCHAR2, p_details IN VARCHAR2
) AS
BEGIN
 INSERT INTO audit_log(actor_id,action,details) VALUES(p_actor_id,p_action,p_details);
END;
/

CREATE OR REPLACE TRIGGER trg_room_status_audit
AFTER UPDATE OF status ON rooms
FOR EACH ROW
BEGIN
 IF :OLD.status <> :NEW.status THEN
  INSERT INTO audit_log(actor_id,action,details)
  VALUES(NULL,'ROOM_STATUS','Room '||:NEW.room_number||': '||:OLD.status||' -> '||:NEW.status);
 END IF;
END;
/

PROMPT Procedure and trigger compiled.
