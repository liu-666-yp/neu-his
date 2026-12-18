-- Codex 辅助搭建。科室字典供 H2 与 MySQL 共享，仅在空库执行。
CREATE TABLE department (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    dept_code VARCHAR(64) NOT NULL UNIQUE,
    dept_name VARCHAR(64) NOT NULL,
    dept_type VARCHAR(64) NOT NULL,
    delmark TINYINT NOT NULL DEFAULT 1,
    CHECK (delmark IN (0, 1))
);

-- Codex 辅助实现。仅教学空库。密码和 JWT 不属于种子数据。
CREATE TABLE employee (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(40) NOT NULL UNIQUE,
    display_name VARCHAR(40) NOT NULL,
    role_code VARCHAR(20) NOT NULL,
    department_id BIGINT NOT NULL,
    enabled TINYINT NOT NULL DEFAULT 1,
    FOREIGN KEY (department_id) REFERENCES department(id)
);
CREATE TABLE patient (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    account_id BIGINT UNIQUE,
    chart_no VARCHAR(40) NOT NULL UNIQUE,
    patient_name VARCHAR(40) NOT NULL,
    identity_no VARCHAR(32) NOT NULL UNIQUE,
    phone VARCHAR(16) NOT NULL,
    gender VARCHAR(8),
    birth_date DATE,
    address VARCHAR(80),
    FOREIGN KEY (account_id) REFERENCES employee(id)
);
CREATE TABLE registration_level (
    id BIGINT PRIMARY KEY, level_name VARCHAR(30) NOT NULL,
    fee DECIMAL(12,2) NOT NULL CHECK (fee >= 0)
);
CREATE TABLE settlement_type (
    id BIGINT PRIMARY KEY, type_name VARCHAR(30) NOT NULL
);
-- 本教学版本按每日循环班次排班，每日用量来自 registration。
CREATE TABLE work_schedule (
    id BIGINT PRIMARY KEY, doctor_id BIGINT NOT NULL, level_id BIGINT NOT NULL,
    period VARCHAR(2) NOT NULL, capacity INT NOT NULL CHECK (capacity > 0),
    UNIQUE (doctor_id, period),
    CHECK (period IN ('AM','PM')),
    FOREIGN KEY (doctor_id) REFERENCES employee(id),
    FOREIGN KEY (level_id) REFERENCES registration_level(id)
);
CREATE TABLE registration (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    patient_id BIGINT NOT NULL, doctor_id BIGINT NOT NULL,
    schedule_id BIGINT NOT NULL, settlement_id BIGINT NOT NULL,
    visit_date DATE NOT NULL, booklet BOOLEAN NOT NULL,
    fee DECIMAL(12,2) NOT NULL CHECK (fee >= 0),
    status VARCHAR(16) NOT NULL CHECK (status IN ('WAITING','ACTIVE','CANCELLED','FINISHED')),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (patient_id) REFERENCES patient(id),
    FOREIGN KEY (doctor_id) REFERENCES employee(id),
    FOREIGN KEY (schedule_id) REFERENCES work_schedule(id),
    FOREIGN KEY (settlement_id) REFERENCES settlement_type(id)
);
CREATE INDEX ix_slot_day ON registration(schedule_id, visit_date, status);
-- T09 默认队列按医生与时间分页。后三列覆盖挂号表返回字段，免去逐行回表。
CREATE INDEX ix_registration_doctor_time ON registration(doctor_id, created_at DESC, id DESC, patient_id, status, fee);
CREATE TABLE medical_record (
    id BIGINT AUTO_INCREMENT PRIMARY KEY, registration_id BIGINT NOT NULL UNIQUE,
    chief_complaint VARCHAR(500) NOT NULL, present_illness VARCHAR(1000),
    treatment VARCHAR(500), past_history VARCHAR(500), allergies VARCHAR(500),
    exam VARCHAR(500), initial_diagnosis VARCHAR(500), advice VARCHAR(500),
    diagnosis VARCHAR(500), plan_text VARCHAR(500),
    FOREIGN KEY (registration_id) REFERENCES registration(id)
);
CREATE TABLE disease (
    id BIGINT PRIMARY KEY, code VARCHAR(20) NOT NULL UNIQUE, name VARCHAR(80) NOT NULL UNIQUE
);
CREATE TABLE record_disease (
    record_id BIGINT NOT NULL, disease_id BIGINT NOT NULL, PRIMARY KEY (record_id,disease_id),
    FOREIGN KEY (record_id) REFERENCES medical_record(id), FOREIGN KEY (disease_id) REFERENCES disease(id)
);
CREATE TABLE service_item (
    id BIGINT PRIMARY KEY, code VARCHAR(24) NOT NULL UNIQUE, kind VARCHAR(12) NOT NULL,
    name VARCHAR(64) NOT NULL, spec VARCHAR(32) NOT NULL, department_id BIGINT NOT NULL,
    price DECIMAL(12,2) NOT NULL CHECK (price > 0),
    CHECK (kind IN ('EXAM','LAB','DISPOSAL')),
    FOREIGN KEY (department_id) REFERENCES department(id)
);
CREATE TABLE drug (
    id BIGINT PRIMARY KEY, code VARCHAR(24) NOT NULL UNIQUE, name VARCHAR(64) NOT NULL,
    spec VARCHAR(32) NOT NULL, unit VARCHAR(16), manufacturer VARCHAR(64), dosage_form VARCHAR(32),
    price DECIMAL(12,2) NOT NULL CHECK (price > 0),
    stock INT NOT NULL CHECK (stock >= 0)
);
-- 每行对应一项独立结算、执行或发药的明细。金额按开立时的单价保存。
CREATE TABLE clinic_order (
    id BIGINT AUTO_INCREMENT PRIMARY KEY, registration_id BIGINT NOT NULL,
    record_id BIGINT NOT NULL, kind VARCHAR(12) NOT NULL,
    service_id BIGINT, drug_id BIGINT, quantity INT NOT NULL CHECK (quantity > 0),
    amount DECIMAL(12,2) NOT NULL CHECK (amount > 0), status VARCHAR(16) NOT NULL,
    purpose VARCHAR(200), body_part VARCHAR(100), remark VARCHAR(200),
    result_text VARCHAR(1000), executor_id BIGINT, reporter_id BIGINT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (registration_id) REFERENCES registration(id),
    FOREIGN KEY (record_id) REFERENCES medical_record(id),
    FOREIGN KEY (service_id) REFERENCES service_item(id),
    FOREIGN KEY (drug_id) REFERENCES drug(id),
    FOREIGN KEY (executor_id) REFERENCES employee(id),
    FOREIGN KEY (reporter_id) REFERENCES employee(id),
    CHECK ((kind='DRUG' AND service_id IS NULL AND drug_id IS NOT NULL)
        OR (kind IN ('EXAM','LAB','DISPOSAL') AND drug_id IS NULL AND service_id IS NOT NULL)),
    CHECK (status IN ('UNPAID','PAID','EXECUTED','REPORTED','DISPENSED','RETURNED','REFUNDED'))
);
CREATE INDEX ix_order_visit ON clinic_order(registration_id,kind,status);
CREATE TABLE exam_application (
    order_id BIGINT PRIMARY KEY, department_id BIGINT NOT NULL,
    FOREIGN KEY (order_id) REFERENCES clinic_order(id),
    FOREIGN KEY (department_id) REFERENCES department(id)
);
CREATE TABLE lab_application (
    order_id BIGINT PRIMARY KEY, department_id BIGINT NOT NULL,
    FOREIGN KEY (order_id) REFERENCES clinic_order(id),
    FOREIGN KEY (department_id) REFERENCES department(id)
);
CREATE TABLE disposal_application (
    order_id BIGINT PRIMARY KEY, department_id BIGINT NOT NULL,
    FOREIGN KEY (order_id) REFERENCES clinic_order(id),
    FOREIGN KEY (department_id) REFERENCES department(id)
);
CREATE TABLE prescription_line (
    order_id BIGINT PRIMARY KEY, record_id BIGINT NOT NULL, drug_id BIGINT NOT NULL,
    usage_text VARCHAR(80) NOT NULL, dose VARCHAR(80) NOT NULL,
    frequency VARCHAR(80) NOT NULL, days INT NOT NULL CHECK (days > 0),
    FOREIGN KEY (order_id) REFERENCES clinic_order(id),
    FOREIGN KEY (record_id) REFERENCES medical_record(id),
    FOREIGN KEY (drug_id) REFERENCES drug(id)
);
-- CHARGE 每单限一次，REFUND 以负数冲回，净收款为 SUM(amount)。
CREATE TABLE payment_entry (
    id BIGINT AUTO_INCREMENT PRIMARY KEY, order_id BIGINT NOT NULL,
    kind VARCHAR(12) NOT NULL, amount DECIMAL(12,2) NOT NULL, operator_id BIGINT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (order_id,kind),
    CHECK ((kind='CHARGE' AND amount>0) OR (kind='REFUND' AND amount<0)),
    FOREIGN KEY (order_id) REFERENCES clinic_order(id),
    FOREIGN KEY (operator_id) REFERENCES employee(id)
);
CREATE TABLE stock_entry (
    id BIGINT AUTO_INCREMENT PRIMARY KEY, order_id BIGINT NOT NULL,
    kind VARCHAR(12) NOT NULL, delta INT NOT NULL, operator_id BIGINT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (order_id,kind),
    CHECK ((kind='DISPENSE' AND delta<0) OR (kind='RETURN' AND delta>0)),
    FOREIGN KEY (order_id) REFERENCES clinic_order(id),
    FOREIGN KEY (operator_id) REFERENCES employee(id)
);
