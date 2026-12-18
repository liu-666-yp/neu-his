-- Codex 生成的模拟科室。第四项用于验证查询不会返回失效科室。
INSERT INTO department (id, dept_code, dept_name, dept_type, delmark) VALUES
    (1, 'DEMO-MED', '内科', '门诊', 1),
    (2, 'DEMO-SUR', '外科', '门诊', 1),
    (3, 'DEMO-LAB', '检验科', '医技', 1),
    (4, 'DEMO-OFF', '停用科室', '门诊', 0);

-- Codex 辅助构造的合成样例。账号目录不含登录口令。
INSERT INTO employee (id,username,display_name,role_code,department_id) VALUES
 (1,'window','窗口一','REGISTRATION',1),(2,'doctor1','模拟林医生','DOCTOR',1),
 (3,'doctor2','模拟陈医生','DOCTOR',2),(4,'check','检查一','CHECK',3),
 (5,'lab','检验一','LAB',3),(6,'pharmacy','药房一','PHARMACY',1),
 (7,'disposal','处置一','DISPOSAL',1),(8,'admin','系统管理员','ADMIN',1),
 (9,'patient','模拟患者账号','PATIENT',1),(10,'preview','只读预览','PREVIEW',1);
INSERT INTO patient (id,account_id,chart_no,patient_name,identity_no,phone,gender) VALUES
 (1,9,'M000001','模拟小宁','DEMO-00001','13900000001','女'),
 (2,NULL,'M000002','模拟小川','DEMO-00002','13900000002','男');
INSERT INTO registration_level (id,level_name,fee) VALUES (1,'普通号',10.00),(2,'专家号',25.00);
INSERT INTO settlement_type (id,type_name) VALUES (1,'自费'),(2,'医保演示');
INSERT INTO work_schedule (id,doctor_id,level_id,period,capacity) VALUES
 (1,2,1,'AM',80),(2,2,1,'PM',80),(3,3,2,'AM',50),(4,3,2,'PM',50);
INSERT INTO registration (id,patient_id,doctor_id,schedule_id,settlement_id,visit_date,booklet,fee,status) VALUES
 (1,1,2,1,1,CURRENT_DATE,FALSE,10.00,'ACTIVE'),
 (2,1,3,3,1,CURRENT_DATE,FALSE,25.00,'ACTIVE'),
 (3,2,3,4,2,CURRENT_DATE,FALSE,25.00,'WAITING');
INSERT INTO medical_record (id,registration_id,chief_complaint) VALUES
 (101,1,'模拟样例一，待复核'),(102,2,'模拟样例二，独立就诊');
INSERT INTO disease (id,code,name) VALUES (1,'SIM-01','模拟疾病甲'),(2,'SIM-02','模拟疾病乙');
INSERT INTO service_item (id,code,kind,name,spec,department_id,price) VALUES
 (1,'EX01','EXAM','模拟超声检查','单部位',3,68.50),
 (2,'EX02','EXAM','模拟影像检查','单次',3,32.10),
 (3,'LA01','LAB','模拟常规检验','单项',3,21.30),
 (4,'TR01','DISPOSAL','模拟换药','单次',1,18.00);
INSERT INTO drug (id,code,name,spec,unit,manufacturer,dosage_form,price,stock) VALUES
 (11,'RX01','教学药品甲','10 片/盒','盒','模拟药厂','片剂',12.35,200),
 (12,'RX02','教学药品乙','6 袋/盒','盒','模拟药厂','颗粒',8.20,100);
