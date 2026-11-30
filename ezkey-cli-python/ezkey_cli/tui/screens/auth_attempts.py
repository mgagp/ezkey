"""
Ezkey - Open Source MFA/Passkey Alternative

Copyright (c) 2025 Ezkey contributors
Licensed under the MIT License. See LICENSE file in the project root for full license information.

TUI Module: Auth Attempts Screen
Description: Screen for querying authentication attempts
"""

from textual.screen import Screen
from textual.widgets import Header, Footer, DataTable, Label
from textual.binding import Binding
from textual.containers import Vertical
from textual.events import Key
from pathlib import Path
import logging

from ..config_persist import save_config
from ...utils.pagination_utils import ADMIN_API_MAX_PAGE_SIZE

log = logging.getLogger(__name__)


class AuthAttemptsScreen(Screen):
  """Authentication attempts screen (read-only list)."""

  BINDINGS = [
      Binding("h", "show_home", "Home"),
      Binding("f", "filter", "Filter"),
      Binding("shift+f", "toggle_follow", "Follow"),
      Binding("r", "refresh", "Refresh"),
      Binding("n", "next_page", "Next"),
      Binding("p", "prev_page", "Prev"),
      Binding("pageup", "prev_page", "Prev"),
      Binding("pagedown", "next_page", "Next"),
      Binding("home", "first_page", "First"),
      Binding("end", "last_page", "Last"),
      Binding("+", "increase_page_size", "More"),
      Binding("-", "decrease_page_size", "Less"),
      Binding("q", "quit", "Quit"),
  ]

  CSS = """
  Screen {
      layout: vertical;
      background: $surface;
  }

  #content {
      height: 1fr;
      padding: 1 2;
  }

  #table {
      height: 1fr;
  }

  #page_info {
      height: auto;
      margin: 1 0 0 0;
  }

  #status_label {
      height: auto;
      margin: 0 0 1 0;
      color: $error;
  }
  """

  def __init__(self, *args, **kwargs):
    super().__init__(*args, **kwargs)
    self.current_page = 0
    self.page_size = 20
    self.page_size_mode = "auto"
    self.total_pages = 0
    self.total_elements = 0
    self.filters = {}
    self.follow_enabled = False
    self.follow_timer = None

  def compose(self):
    """Compose the auth attempts screen."""
    yield Header(show_clock=True)
    with Vertical(id="content"):
      yield Label("Auth Attempts", id="title")
      yield Label("", id="status_label")
      yield Label("Follow: OFF", id="follow_status")
      yield Label("", id="page_info")
      yield DataTable(id="table")
    yield Footer()

  def on_mount(self) -> None:
    """Called when screen is mounted."""
    log.debug("AuthAttemptsScreen mounted")
    table = self.query_one("#table", DataTable)
    table.add_columns(
        "ID",
        "Status",
        "Enrollment",
        "Integration",
        "Created",
        "Expires"
    )
    table.cursor_type = "row"
    self._apply_page_size(auto=True)
    self._load_auth_attempts()
    self._update_follow_label()

  def on_key(self, event: Key) -> None:
    """Handle paging keys regardless of focus."""
    key = event.key.lower()
    if key in ("pageup", "pgup"):
      self.action_prev_page()
      event.stop()
    elif key in ("pagedown", "pgdn"):
      self.action_next_page()
      event.stop()
    elif key == "home":
      self.action_first_page()
      event.stop()
    elif key == "end":
      self.action_last_page()
      event.stop()

  def on_resize(self) -> None:
    """Auto-adjust page size to available space."""
    if self.page_size_mode == "auto":
      self._apply_page_size(auto=True)
    else:
      self._cap_page_size_to_viewport()

  def on_unmount(self) -> None:
    """Stop follow timer on unmount."""
    self._stop_follow()

  def on_data_table_row_selected(self, event: DataTable.RowSelected) -> None:
    """Handle row selection (Enter key)."""
    table = self.query_one("#table", DataTable)
    row_key = event.row_key
    row_data = table.get_row(row_key)

    if row_data:
      auth_attempt_id = int(row_data[0])
      log.debug(f"Opening detail for auth attempt {auth_attempt_id}")
      from .auth_attempt_detail import AuthAttemptDetailScreen
      self.app.push_screen(AuthAttemptDetailScreen(auth_attempt_id))

  def _load_auth_attempts(self) -> None:
    """Load auth attempts from API."""
    api_client = self.app.api_client
    if not api_client:
      log.warning("No API client available")
      self._set_status("No API client available")
      return

    response = api_client.get_auth_attempts_list(
        page=self.current_page,
        size=self.page_size,
        status=self.filters.get("status"),
        enrollment_id=self.filters.get("enrollment_id"),
        integration_id=self.filters.get("integration_id"),
        created_after=self.filters.get("created_after"),
        created_before=self.filters.get("created_before"),
        sort=self.filters.get("sort")
    )

    if not response:
      log.warning("No auth attempts response")
      self._set_status("Failed to load auth attempts")
      table = self.query_one("#table", DataTable)
      table.clear()
      if api_client.last_auth_error and hasattr(self.app, "handle_auth_error"):
        self.app.handle_auth_error()
      return

    self._set_status("")

    content = response.get("content", [])
    content = self._apply_client_side_filters(content)
    page_info = response.get("page", {}) if isinstance(response.get("page"), dict) else {}
    self.total_elements = page_info.get("totalElements", 0)
    self.total_pages = page_info.get("totalPages", 0)
    self.current_page = page_info.get("number", self.current_page)

    table = self.query_one("#table", DataTable)
    table.clear()

    for item in content:
      auth_attempt_id = item.get("authAttemptId", "")
      status = item.get("authAttemptStatus") or item.get("status", "")
      enrollment_id = item.get("enrollmentId", "")
      integration_id = item.get("integrationId", "")
      created_at = item.get("createdAt", "")
      expires_at = item.get("expiresAt", "")

      table.add_row(
          str(auth_attempt_id),
          str(status),
          str(enrollment_id),
          str(integration_id),
          str(created_at),
          str(expires_at)
      )

    page_label = self.query_one("#page_info", Label)
    page_label.update(
        f"Page {self.current_page + 1} / {max(self.total_pages, 1)} · Total {self.total_elements}"
    )

  def _apply_client_side_filters(self, content: list) -> list:
    """Apply filters locally as a safety net."""
    status = self.filters.get("status")
    enrollment_id = self.filters.get("enrollment_id")
    integration_id = self.filters.get("integration_id")

    def matches(item: dict) -> bool:
      current_status = item.get("authAttemptStatus") or item.get("status")
      if status and str(current_status) != status:
        return False
      if enrollment_id is not None and item.get("enrollmentId") != enrollment_id:
        return False
      if integration_id is not None and item.get("integrationId") != integration_id:
        return False
      return True

    return [item for item in content if matches(item)]

  def _set_status(self, message: str) -> None:
    """Set status label text."""
    status_label = self.query_one("#status_label", Label)
    status_label.update(message)

  def _update_follow_label(self) -> None:
    """Update follow status label."""
    label = self.query_one("#follow_status", Label)
    label.update("Follow: ON" if self.follow_enabled else "Follow: OFF")

  def _start_follow(self) -> None:
    """Start auto-refresh timer."""
    if self.follow_timer:
      self.follow_timer.stop()
    self.follow_timer = self.set_interval(5.0, self._load_auth_attempts)

  def _stop_follow(self) -> None:
    """Stop auto-refresh timer."""
    if self.follow_timer:
      self.follow_timer.stop()
      self.follow_timer = None

  def _apply_page_size(self, auto: bool = False) -> None:
    """Apply page size from config or auto-size."""
    config = getattr(self.app, "config", None)
    if auto:
      saved = self._get_saved_page_size(config)
      if saved:
        if self._is_table_ready():
          self.page_size = min(saved, self._max_rows())
        else:
          self.page_size = saved
        self.page_size_mode = "manual"
        return

      rows = self._max_rows()
      if rows != self.page_size:
        self.page_size = rows
        self.page_size_mode = "auto"

  def _persist_page_size(self) -> None:
    """Persist page size to config."""
    config = getattr(self.app, "config", None)
    if not config:
      return
    config.set("pageSize", min(self.page_size, ADMIN_API_MAX_PAGE_SIZE))
    local_config_path = Path.cwd() / "ezkey.json"
    if local_config_path.exists():
      save_config(self.app, config, global_config=False)
    save_config(self.app, config, global_config=True)

  def _get_saved_page_size(self, config) -> int:
    """Get saved page size from config, with type normalization."""
    if not config:
      return 0
    saved = config.get("pageSize")
    if isinstance(saved, int):
      return min(saved, ADMIN_API_MAX_PAGE_SIZE) if saved > 0 else 0
    if isinstance(saved, str) and saved.isdigit():
      return min(int(saved), ADMIN_API_MAX_PAGE_SIZE)
    return 0

  def _max_rows(self) -> int:
    """Maximum rows that fit in the current viewport."""
    table = self.query_one("#table", DataTable)
    if table.size.height <= 0:
      return 0
    return min(ADMIN_API_MAX_PAGE_SIZE, max(10, table.size.height - 2))

  def _is_table_ready(self) -> bool:
    """Check if table has a measured size."""
    table = self.query_one("#table", DataTable)
    return table.size.height > 0

  def _cap_page_size_to_viewport(self) -> None:
    """Clamp manual page size to viewport if needed."""
    max_rows = self._max_rows()
    if max_rows and self.page_size > max_rows:
      self.page_size = max_rows

  def action_show_home(self) -> None:
    """Switch to home screen."""
    log.debug("Switching to home screen")
    self.app.pop_screen()

  def action_filter(self) -> None:
    """Open filter modal."""
    log.debug("Opening auth attempt filter modal")
    from .auth_attempt_filter import AuthAttemptFilterModal

    def on_filter_result(filters: dict) -> None:
      if filters is not None:
        log.info(f"Auth attempt filters applied: {filters}")
        self.filters = filters
        self.current_page = 0
        self._load_auth_attempts()

    self.app.push_screen(AuthAttemptFilterModal(current_filters=self.filters), on_filter_result)

  def action_refresh(self) -> None:
    """Refresh auth attempts list."""
    log.debug("Refreshing auth attempts")
    self._load_auth_attempts()

  def action_toggle_follow(self) -> None:
    """Toggle follow (auto-refresh)."""
    self.follow_enabled = not self.follow_enabled
    if self.follow_enabled:
      self._start_follow()
    else:
      self._stop_follow()
    self._update_follow_label()

  def action_next_page(self) -> None:
    """Go to next page."""
    if self.total_pages and self.current_page + 1 < self.total_pages:
      self.current_page += 1
      self._load_auth_attempts()

  def action_prev_page(self) -> None:
    """Go to previous page."""
    if self.current_page > 0:
      self.current_page -= 1
      self._load_auth_attempts()

  def action_first_page(self) -> None:
    """Go to first page."""
    if self.current_page != 0:
      self.current_page = 0
      self._load_auth_attempts()

  def action_last_page(self) -> None:
    """Go to last page."""
    if self.total_pages and self.current_page + 1 < self.total_pages:
      self.current_page = self.total_pages - 1
      self._load_auth_attempts()

  def action_increase_page_size(self) -> None:
    """Increase page size."""
    self.page_size = min(self.page_size + 5, self._max_rows())
    self.page_size_mode = "manual"
    self.current_page = 0
    self._persist_page_size()
    self._load_auth_attempts()

  def action_decrease_page_size(self) -> None:
    """Decrease page size."""
    self.page_size = max(self.page_size - 5, 5)
    self.page_size_mode = "manual"
    self.current_page = 0
    self._persist_page_size()
    self._load_auth_attempts()

  def action_quit(self) -> None:
    """Quit the application."""
    self.app.exit()
