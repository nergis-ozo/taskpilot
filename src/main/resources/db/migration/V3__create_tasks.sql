CREATE TABLE tasks (
    id          BIGINT        NOT NULL AUTO_INCREMENT,
    title       VARCHAR(200)  NOT NULL,
    description VARCHAR(5000) NULL,
    status      VARCHAR(20)   CHARACTER SET utf8mb4 NOT NULL,
    project_id  BIGINT        NOT NULL,
    assignee_id BIGINT        NULL,
    created_at  DATETIME(6)   NOT NULL,
    updated_at  DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    INDEX idx_tasks_project_id (project_id),
    INDEX idx_tasks_assignee_id (assignee_id),
    INDEX idx_tasks_project_id_status (project_id, status),
    CONSTRAINT fk_tasks_project FOREIGN KEY (project_id) REFERENCES projects (id) ON DELETE RESTRICT,
    CONSTRAINT fk_tasks_assignee FOREIGN KEY (assignee_id) REFERENCES users (id) ON DELETE RESTRICT,
    -- The binary collation makes the comparison exact: the column's default collation ignores case.
    CONSTRAINT chk_tasks_status CHECK (status COLLATE utf8mb4_0900_bin IN ('TODO', 'IN_PROGRESS', 'DONE'))
) DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
