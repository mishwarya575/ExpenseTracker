CREATE DATABASE IF NOT EXISTS expense_tracker
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_unicode_ci;

USE expense_tracker;

CREATE TABLE IF NOT EXISTS users (
    user_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    full_name VARCHAR(100) NOT NULL,
    email VARCHAR(254) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id),
    UNIQUE KEY uq_users_email (email)
) ENGINE = InnoDB;

CREATE TABLE IF NOT EXISTS categories (
    category_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    name VARCHAR(60) NOT NULL,
    type ENUM('INCOME', 'EXPENSE') NOT NULL,
    PRIMARY KEY (category_id),
    UNIQUE KEY uq_categories_name_type (name, type)
) ENGINE = InnoDB;

CREATE TABLE IF NOT EXISTS transactions (
    transaction_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id BIGINT UNSIGNED NOT NULL,
    category_id BIGINT UNSIGNED NOT NULL,
    type ENUM('INCOME', 'EXPENSE') NOT NULL,
    amount DECIMAL(12, 2) NOT NULL,
    transaction_date DATE NOT NULL,
    description VARCHAR(255) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
        ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (transaction_id),
    KEY idx_transactions_user_date (user_id, transaction_date),
    KEY idx_transactions_user_category (user_id, category_id),
    CONSTRAINT chk_transactions_amount_positive CHECK (amount > 0),
    CONSTRAINT fk_transactions_user
        FOREIGN KEY (user_id) REFERENCES users (user_id)
        ON DELETE CASCADE,
    CONSTRAINT fk_transactions_category
        FOREIGN KEY (category_id) REFERENCES categories (category_id)
        ON DELETE RESTRICT
) ENGINE = InnoDB;

CREATE TABLE IF NOT EXISTS budgets (
    budget_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id BIGINT UNSIGNED NOT NULL,
    category_id BIGINT UNSIGNED NULL,
    budget_category_scope_id BIGINT UNSIGNED
        GENERATED ALWAYS AS (IFNULL(category_id, 0)) STORED,
    year SMALLINT UNSIGNED NOT NULL,
    month TINYINT UNSIGNED NOT NULL,
    amount DECIMAL(12, 2) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (budget_id),
    UNIQUE KEY uq_budgets_user_category_month
        (user_id, budget_category_scope_id, year, month),
    KEY idx_budgets_user_month (user_id, year, month),
    CONSTRAINT chk_budgets_month_valid CHECK (month BETWEEN 1 AND 12),
    CONSTRAINT chk_budgets_amount_positive CHECK (amount > 0),
    CONSTRAINT fk_budgets_user
        FOREIGN KEY (user_id) REFERENCES users (user_id)
        ON DELETE CASCADE,
    CONSTRAINT fk_budgets_category
        FOREIGN KEY (category_id) REFERENCES categories (category_id)
        ON DELETE RESTRICT
) ENGINE = InnoDB;

INSERT IGNORE INTO categories (name, type) VALUES
    ('Salary', 'INCOME'),
    ('Freelance', 'INCOME'),
    ('Investment', 'INCOME'),
    ('Other income', 'INCOME'),
    ('Food', 'EXPENSE'),
    ('Transport', 'EXPENSE'),
    ('Housing', 'EXPENSE'),
    ('Utilities', 'EXPENSE'),
    ('Health', 'EXPENSE'),
    ('Education', 'EXPENSE'),
    ('Entertainment', 'EXPENSE'),
    ('Shopping', 'EXPENSE'),
    ('Other expense', 'EXPENSE');
