INSERT INTO project (project_id, owner_id, name, collection_purpose, email_enabled, status)
VALUES ('71c46a95-e328-47a5-92e7-a9018e5a5de6','fbc389d7-9e3a-4fd3-a2f2-6b120be15dbe',
        '공지', '학교 공지 모아보기', true, 'ACTIVE');

INSERT INTO project_source (project_source_id, project_id, submitted_list_url, status)
VALUES ('95f7d7de-ec00-4fbe-b430-fa3a79763c18','71c46a95-e328-47a5-92e7-a9018e5a5de6',
        'https://school.example/notices', 'ACTIVE');
