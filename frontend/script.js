"use strict";

if (
  window.location.search
  && (window.location.protocol === "http:"
    || window.location.protocol === "https:")
) {
  window.history.replaceState(
    null,
    "",
    window.location.pathname + window.location.hash
  );
}

const authScreen = document.getElementById("auth-screen");
const dashboardView = document.getElementById("dashboard-view");
const authMessage = document.getElementById("auth-message");
const dashboardMessage = document.getElementById("dashboard-message");
const loginForm = document.getElementById("login-form");
const registerForm = document.getElementById("register-form");
const logoutButton = document.getElementById("logout-button");
const reportMonth = document.getElementById("report-month");
const budgetMonth = document.getElementById("budget-month");
const categoryFilter = document.getElementById("category-filter");
const transactionCategory = document.getElementById("transaction-category");
const transactionType = document.getElementById("transaction-type");
const transactionForm = document.getElementById("transaction-form");
const transactionDialog = document.getElementById("transaction-dialog");
const transactionTableBody = document.getElementById("transaction-table-body");
const categoryLegend = document.getElementById("category-legend");
const menuButton = document.getElementById("menu-button");
const sidebar = document.getElementById("sidebar");

let categories = [];
let transactions = [];
let filterTimer;
let transactionRequestNumber = 0;
let dashboardRequestNumber = 0;

async function requestApi(path, options) {
  let response;
  try {
    response = await fetch(path, {
      credentials: "same-origin",
      ...options
    });
  } catch {
    throw new Error("Could not reach the server. Make sure the Java app is running.");
  }

  let result;
  try {
    result = await response.json();
  } catch {
    throw new Error("The server returned an unreadable response.");
  }

  if (!response.ok) {
    const error = new Error(result.error || "The request could not be completed.");
    error.status = response.status;
    throw error;
  }

  return result;
}

function formRequest(form) {
  return {
    method: "POST",
    headers: {
      "Content-Type": "application/x-www-form-urlencoded",
      "Accept": "application/json"
    },
    body: new URLSearchParams(new FormData(form))
  };
}

function showAuthMessage(message) {
  authMessage.textContent = message;
  authMessage.hidden = false;
}

function showDashboardMessage(message) {
  dashboardMessage.textContent = message;
  dashboardMessage.hidden = false;
}

function clearMessages() {
  authMessage.textContent = "";
  authMessage.hidden = true;
  dashboardMessage.textContent = "";
  dashboardMessage.hidden = true;
}

function setFormBusy(form, busy) {
  const submitButton = form.querySelector('button[type="submit"]');
  submitButton.disabled = busy;
}

function currentMonth() {
  const date = new Date();
  return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, "0")}`;
}

function currentDate() {
  const date = new Date();
  return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, "0")}`
    + `-${String(date.getDate()).padStart(2, "0")}`;
}

function formatCurrency(value) {
  return new Intl.NumberFormat("en-IN", {
    style: "currency",
    currency: "INR",
    maximumFractionDigits: 2
  }).format(Number(value) || 0);
}

function formatDate(value) {
  const date = new Date(`${value}T00:00:00`);
  return new Intl.DateTimeFormat("en-IN", {
    day: "numeric",
    month: "short",
    year: "numeric"
  }).format(date);
}

function showDashboard(user) {
  clearMessages();
  authScreen.hidden = true;
  dashboardView.hidden = false;

  const fullName = user.fullName || "there";
  document.getElementById("welcome-name").textContent =
    fullName.trim().split(/\s+/)[0] || "there";
  document.getElementById("sidebar-user-name").textContent = fullName;
  document.getElementById("sidebar-user-email").textContent = user.email || "";
  document.getElementById("user-avatar").textContent =
    fullName.trim().charAt(0).toUpperCase() || "U";

  if (!reportMonth.value) {
    reportMonth.value = currentMonth();
  }
  if (!budgetMonth.value) {
    budgetMonth.value = reportMonth.value;
  }
  void refreshDashboard().catch(showRequestError);
}

function showSignIn(message) {
  dashboardView.hidden = true;
  authScreen.hidden = false;
  clearMessages();
  if (message) {
    showAuthMessage(message);
  }
}

function setCategoryOptions(select, includeAllOption, typeFilter) {
  const selectedValue = select.value;
  const placeholder = includeAllOption
    ? new Option("All categories", "")
    : new Option("Choose a category", "");
  select.replaceChildren(placeholder);

  for (const category of categories) {
    if (typeFilter && category.type !== typeFilter) {
      continue;
    }
    const option = new Option(category.name, String(category.categoryId));
    option.dataset.type = category.type;
    select.add(option);
  }
  if (selectedValue) {
    select.value = selectedValue;
  }
}

function refreshTransactionCategoryOptions(selectedCategoryId) {
  const currentType = transactionType.value;
  const selectedValue = selectedCategoryId
    ? String(selectedCategoryId)
    : transactionCategory.value;
  setCategoryOptions(transactionCategory, false, currentType);
  transactionCategory.disabled = !currentType;
  if (selectedValue) {
    transactionCategory.value = selectedValue;
  }
}

function transactionQuery() {
  const query = new URLSearchParams();
  if (reportMonth.value) {
    query.set("month", reportMonth.value);
  }
  const search = document.getElementById("transaction-search").value.trim();
  const categoryId = categoryFilter.value;
  const from = document.getElementById("date-from").value;
  const to = document.getElementById("date-to").value;
  if (search) query.set("search", search);
  if (categoryId) query.set("categoryId", categoryId);
  if (from) query.set("from", from);
  if (to) query.set("to", to);
  return query;
}

async function refreshDashboard() {
  const requestNumber = ++dashboardRequestNumber;
  const transactionNumber = ++transactionRequestNumber;
  const month = reportMonth.value || currentMonth();
  const [summary, loadedCategories, loadedTransactions] = await Promise.all([
    requestApi(`/api/dashboard?month=${encodeURIComponent(month)}`, {
      method: "GET"
    }),
    requestApi("/api/categories", { method: "GET" }),
    requestApi(`/api/transactions?${transactionQuery()}`, { method: "GET" })
  ]);
  if (requestNumber !== dashboardRequestNumber) {
    return;
  }

  categories = loadedCategories;
  setCategoryOptions(categoryFilter, true, null);
  setCategoryOptions(transactionCategory, false, transactionType.value);
  if (transactionNumber === transactionRequestNumber) {
    transactions = loadedTransactions;
    renderTransactions(transactions);
  }
  renderSummary(summary);
  renderCategoryChart(summary.expenseCategories || []);
}

async function refreshTransactions() {
  const requestNumber = ++transactionRequestNumber;
  const result = await requestApi(
    `/api/transactions?${transactionQuery()}`,
    { method: "GET" }
  );
  if (requestNumber === transactionRequestNumber) {
    transactions = result;
    renderTransactions(transactions);
  }
}

function renderSummary(summary) {
  document.getElementById("available-balance").textContent =
    formatCurrency(summary.balance);
  document.getElementById("total-income").textContent =
    formatCurrency(summary.totalIncome);
  document.getElementById("total-expenses").textContent =
    formatCurrency(summary.totalExpenses);

  const budget = summary.budget;
  const progress = document.getElementById("budget-progress");
  const caption = document.getElementById("budget-caption");
  const status = document.getElementById("budget-status");
  if (budget.limit === null) {
    progress.textContent = "—";
    caption.textContent = "Set a budget to track progress";
    status.textContent = "";
    status.classList.remove("is-over-budget");
    dashboardMessage.hidden = true;
    return;
  }

  const percentage = Number(budget.percentage) || 0;
  progress.textContent = `${Math.round(percentage)}%`;
  caption.textContent =
    `${formatCurrency(budget.spent)} of ${formatCurrency(budget.limit)} used`;

  if (budget.exceeded) {
    const overBy = Number(budget.spent) - Number(budget.limit);
    const alert = `Monthly budget exceeded by ${formatCurrency(overBy)}.`;
    status.textContent = alert;
    status.classList.add("is-over-budget");
    showDashboardMessage(alert);
  } else {
    status.textContent =
      `${formatCurrency(budget.remaining)} remaining this month.`;
    status.classList.remove("is-over-budget");
    dashboardMessage.hidden = true;
  }
}

function renderTransactions(items) {
  transactionTableBody.replaceChildren();
  if (items.length === 0) {
    const row = document.createElement("tr");
    row.className = "empty-row";
    const cell = document.createElement("td");
    cell.colSpan = 6;
    cell.textContent = "No transactions match these filters.";
    row.append(cell);
    transactionTableBody.append(row);
    return;
  }

  for (const transaction of items) {
    const row = document.createElement("tr");
    const nameCell = document.createElement("td");
    nameCell.textContent =
      transaction.description || transaction.categoryName;
    const categoryCell = document.createElement("td");
    categoryCell.textContent = transaction.categoryName;
    const dateCell = document.createElement("td");
    dateCell.textContent = formatDate(transaction.transactionDate);
    const typeCell = document.createElement("td");
    const badge = document.createElement("span");
    badge.className = `type-badge ${transaction.type.toLowerCase()}`;
    badge.textContent =
      transaction.type === "INCOME" ? "Income" : "Expense";
    typeCell.append(badge);
    const amountCell = document.createElement("td");
    amountCell.className = "transaction-amount";
    const sign = transaction.type === "INCOME" ? "+" : "−";
    amountCell.textContent = `${sign}${formatCurrency(transaction.amount)}`;
    amountCell.classList.add(
      transaction.type === "INCOME" ? "income-text" : "expense-text"
    );
    const actionsCell = document.createElement("td");
    actionsCell.className = "row-actions";
    actionsCell.append(
      createRowAction("Edit", "edit", transaction.transactionId),
      createRowAction("Delete", "delete", transaction.transactionId)
    );
    row.append(
      nameCell, categoryCell, dateCell, typeCell, amountCell, actionsCell
    );
    transactionTableBody.append(row);
  }
}

function createRowAction(label, action, transactionId) {
  const button = document.createElement("button");
  button.type = "button";
  button.className = `row-action row-action-${action}`;
  button.dataset.action = action;
  button.dataset.transactionId = String(transactionId);
  button.textContent = label;
  button.setAttribute(
    "aria-label",
    `${label} transaction ${transactionId}`
  );
  return button;
}

function renderCategoryChart(items) {
  const canvas = document.getElementById("category-chart");
  const emptyMessage = document.getElementById("category-chart-empty");
  const context = canvas.getContext("2d");
  const colors = [
    "#4774e8", "#35b99f", "#ed9e4f", "#9b79da", "#e36d70",
    "#48a7c7", "#d27db1", "#83a84e", "#6f7f9b", "#d2b345"
  ];
  categoryLegend.replaceChildren();

  const validItems = items.filter((item) => Number(item.amount) > 0);
  const total = validItems.reduce(
    (sum, item) => sum + Number(item.amount), 0
  );
  const bounds = canvas.getBoundingClientRect();
  const scale = window.devicePixelRatio || 1;
  const width = Math.max(bounds.width, 1);
  const height = 220;
  canvas.width = Math.round(width * scale);
  canvas.height = Math.round(height * scale);
  context.setTransform(scale, 0, 0, scale, 0, 0);
  context.clearRect(0, 0, width, height);

  if (total <= 0) {
    emptyMessage.hidden = false;
    return;
  }
  emptyMessage.hidden = true;

  const centerX = width / 2;
  const centerY = height / 2;
  const outerRadius = Math.min(width * 0.28, height * 0.43);
  const innerRadius = outerRadius * 0.64;
  let startAngle = -Math.PI / 2;

  validItems.forEach((item, index) => {
    const amount = Number(item.amount);
    const endAngle = startAngle + (amount / total) * Math.PI * 2;
    context.beginPath();
    context.arc(centerX, centerY, outerRadius, startAngle, endAngle);
    context.arc(centerX, centerY, innerRadius, endAngle, startAngle, true);
    context.closePath();
    context.fillStyle = colors[index % colors.length];
    context.fill();
    startAngle = endAngle;

    const entry = document.createElement("li");
    const dot = document.createElement("span");
    dot.className = "legend-dot";
    dot.style.backgroundColor = colors[index % colors.length];
    dot.setAttribute("aria-hidden", "true");
    const name = document.createElement("span");
    name.className = "legend-name";
    name.textContent = item.name;
    const amountLabel = document.createElement("strong");
    amountLabel.textContent = formatCurrency(item.amount);
    entry.append(dot, name, amountLabel);
    categoryLegend.append(entry);
  });

  context.fillStyle = "#19253a";
  context.textAlign = "center";
  context.textBaseline = "middle";
  context.font = "700 14px Segoe UI, Arial, sans-serif";
  context.fillText(formatCurrency(total), centerX, centerY - 5);
  context.fillStyle = "#748096";
  context.font = "10px Segoe UI, Arial, sans-serif";
  context.fillText("expenses", centerX, centerY + 13);
}

function openTransactionDialog(transaction) {
  if (categories.length === 0) {
    showDashboardMessage("Categories are still loading. Please try again.");
    return;
  }
  transactionForm.reset();
  document.getElementById("transaction-id").value =
    transaction ? String(transaction.transactionId) : "";
  document.getElementById("transaction-dialog-title").textContent =
    transaction ? "Edit transaction" : "Add transaction";
  document.getElementById("save-transaction-button").textContent =
    transaction ? "Save changes" : "Save transaction";
  document.getElementById("transaction-amount").value =
    transaction ? String(transaction.amount) : "";
  document.getElementById("transaction-date").value =
    transaction ? transaction.transactionDate : currentDate();
  document.getElementById("transaction-description").value =
    transaction ? transaction.description || "" : "";
  transactionType.value = transaction ? transaction.type : "";
  refreshTransactionCategoryOptions(
    transaction ? transaction.categoryId : null
  );
  transactionDialog.showModal();
}

function showRequestError(error) {
  showDashboardMessage(error.message || "The request could not be completed.");
}

loginForm.addEventListener("submit", async (event) => {
  event.preventDefault();
  if (!loginForm.reportValidity()) {
    return;
  }

  clearMessages();
  setFormBusy(loginForm, true);
  try {
    const result = await requestApi("/api/login", formRequest(loginForm));
    showDashboard(result.user);
    loginForm.reset();
  } catch (error) {
    showAuthMessage(error.message);
  } finally {
    setFormBusy(loginForm, false);
  }
});

registerForm.addEventListener("submit", async (event) => {
  event.preventDefault();
  if (!registerForm.reportValidity()) {
    return;
  }

  clearMessages();
  setFormBusy(registerForm, true);
  try {
    const result = await requestApi("/api/register", formRequest(registerForm));
    registerForm.reset();
    document.querySelector(".register-details").open = false;
    document.getElementById("login-email").value = result.user.email;
    showAuthMessage(result.message);
  } catch (error) {
    showAuthMessage(error.message);
  } finally {
    setFormBusy(registerForm, false);
  }
});

document.getElementById("add-transaction-button").addEventListener(
  "click",
  () => openTransactionDialog(null)
);

transactionType.addEventListener("change", () => {
  refreshTransactionCategoryOptions(null);
});

document.getElementById("close-transaction-dialog").addEventListener(
  "click",
  () => transactionDialog.close()
);
document.getElementById("cancel-transaction").addEventListener(
  "click",
  () => transactionDialog.close()
);
transactionDialog.addEventListener("click", (event) => {
  if (event.target === transactionDialog) {
    transactionDialog.close();
  }
});

transactionForm.addEventListener("submit", async (event) => {
  event.preventDefault();
  if (!transactionForm.reportValidity()) {
    return;
  }

  const transactionId = document.getElementById("transaction-id").value;
  const body = new URLSearchParams(new FormData(transactionForm));
  body.delete("transactionId");
  const request = {
    method: transactionId ? "PUT" : "POST",
    headers: {
      "Content-Type": "application/x-www-form-urlencoded",
      "Accept": "application/json"
    },
    body
  };
  const path = transactionId
    ? `/api/transactions/${encodeURIComponent(transactionId)}`
    : "/api/transactions";
  const submitButton = document.getElementById("save-transaction-button");
  submitButton.disabled = true;
  try {
    const result = await requestApi(path, request);
    transactionDialog.close();
    await refreshDashboard();
    showDashboardMessage(result.message);
  } catch (error) {
    showDashboardMessage(error.message);
  } finally {
    submitButton.disabled = false;
  }
});

transactionTableBody.addEventListener("click", async (event) => {
  if (!(event.target instanceof Element)) {
    return;
  }
  const button = event.target.closest("button[data-action]");
  if (!button) {
    return;
  }
  const transaction = transactions.find(
    (item) => String(item.transactionId) === button.dataset.transactionId
  );
  if (!transaction) {
    showDashboardMessage("That transaction is no longer available.");
    return;
  }
  if (button.dataset.action === "edit") {
    openTransactionDialog(transaction);
    return;
  }
  if (!window.confirm("Delete this transaction? This cannot be undone.")) {
    return;
  }

  button.disabled = true;
  try {
    const result = await requestApi(
      `/api/transactions/${encodeURIComponent(transaction.transactionId)}`,
      { method: "DELETE" }
    );
    await refreshDashboard();
    showDashboardMessage(result.message);
  } catch (error) {
    showDashboardMessage(error.message);
  } finally {
    button.disabled = false;
  }
});

const filterForm = document.getElementById("transaction-filter-form");
filterForm.addEventListener("submit", (event) => {
  event.preventDefault();
  refreshTransactions().catch(showRequestError);
});

document.getElementById("transaction-search").addEventListener("input", () => {
  window.clearTimeout(filterTimer);
  filterTimer = window.setTimeout(() => {
    refreshTransactions().catch(showRequestError);
  }, 250);
});

for (const filter of [
  categoryFilter,
  document.getElementById("date-from"),
  document.getElementById("date-to")
]) {
  filter.addEventListener("change", () => {
    refreshTransactions().catch(showRequestError);
  });
}

filterForm.addEventListener("reset", () => {
  window.setTimeout(() => {
    refreshTransactions().catch(showRequestError);
  }, 0);
});

reportMonth.addEventListener("change", () => {
  budgetMonth.value = reportMonth.value;
  refreshDashboard().catch(showRequestError);
});

document.getElementById("budget-form").addEventListener(
  "submit",
  async (event) => {
    event.preventDefault();
    const form = event.currentTarget;
    if (!form.reportValidity()) {
      return;
    }
    const button = form.querySelector('button[type="submit"]');
    button.disabled = true;
    try {
      const body = new URLSearchParams(new FormData(form));
      const result = await requestApi("/api/budget", {
        method: "PUT",
        headers: {
          "Content-Type": "application/x-www-form-urlencoded",
          "Accept": "application/json"
        },
        body
      });
      reportMonth.value = budgetMonth.value;
      await refreshDashboard();
      const message = result.exceeded
        ? `Budget saved. You are over by ${formatCurrency(
          Number(result.spent) - Number(result.limit)
        )}.`
        : "Monthly budget saved.";
      document.getElementById("budget-status").textContent = message;
      showDashboardMessage(message);
    } catch (error) {
      showDashboardMessage(error.message);
    } finally {
      button.disabled = false;
    }
  }
);

menuButton.addEventListener("click", () => {
  const open = sidebar.classList.toggle("is-open");
  menuButton.setAttribute("aria-expanded", String(open));
});

document.querySelectorAll(".sidebar-nav .nav-link").forEach((link) => {
  link.addEventListener("click", () => {
    document.querySelectorAll(".sidebar-nav .nav-link").forEach((item) => {
      item.classList.toggle("is-active", item === link);
    });
    sidebar.classList.remove("is-open");
    menuButton.setAttribute("aria-expanded", "false");
  });
});

logoutButton.addEventListener("click", async () => {
  logoutButton.disabled = true;
  try {
    await requestApi("/api/logout", { method: "POST" });
    showSignIn("You have been logged out.");
  } catch (error) {
    showDashboardMessage(error.message);
  } finally {
    logoutButton.disabled = false;
  }
});

async function restoreSession() {
  try {
    const result = await requestApi("/api/auth/session", { method: "GET" });
    showDashboard(result.user);
  } catch (error) {
    if (error.status !== 401) {
      showAuthMessage(error.message);
    }
  }
}

reportMonth.value = currentMonth();
budgetMonth.value = reportMonth.value;
document.getElementById("transaction-date").value =
  currentDate();
transactionType.value = "";
setCategoryOptions(categoryFilter, true, null);
setCategoryOptions(transactionCategory, false, null);
transactionCategory.disabled = true;

restoreSession();
