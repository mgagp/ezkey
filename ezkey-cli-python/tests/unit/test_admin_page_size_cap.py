"""
Ezkey - Open Source MFA/Passkey Alternative

Copyright (c) 2026 Ezkey contributors
Licensed under the MIT License. See LICENSE file in the project root for full license information.

Test Component: Admin API page-size cap in the CLI and TUI (#1586 E7)
Description: No call asks for more than 100 rows; dashboard totals come from totalElements.
"""

from types import SimpleNamespace

import pytest

from ezkey_cli.tui.api_client import ApiClient
from ezkey_cli.tui.screens.admin_provisioning import AdminProvisioningScreen
from ezkey_cli.tui.screens.api_keys import ApiKeysScreen
from ezkey_cli.tui.screens.audit_logs import AuditLogsScreen
from ezkey_cli.tui.screens.auth_attempts import AuthAttemptsScreen
from ezkey_cli.tui.screens.encryption_keys import EncryptionKeysScreen
from ezkey_cli.tui.screens.enrollments import EnrollmentsScreen
from ezkey_cli.tui.screens.integrations import IntegrationsScreen
from ezkey_cli.tui.screens.reencryption_batches import ReencryptionBatchesScreen
from ezkey_cli.tui.screens.tenants import TenantsScreen
from ezkey_cli.utils.pagination_utils import ADMIN_API_MAX_PAGE_SIZE

PAGINATED_SCREENS = [
    AdminProvisioningScreen,
    ApiKeysScreen,
    AuditLogsScreen,
    AuthAttemptsScreen,
    EncryptionKeysScreen,
    EnrollmentsScreen,
    IntegrationsScreen,
    ReencryptionBatchesScreen,
    TenantsScreen,
]


class TestDashboardStats:
  """get_dashboard_stats never asks for a page above the Admin API maximum."""

  def test_totals_and_failures_come_from_total_elements(self, monkeypatch):
    client = ApiClient("http://admin.test", "token")
    calls = []
    totals = {None: 1234, "REJECTED": 7, "EXPIRED": 5}

    def fake_get(path, params=None):
      calls.append((path, dict(params or {})))
      if path == "/api/v1/auth-attempts":
        return {"content": [{}], "page": {"totalElements": totals[params.get("status")]}}
      return {"content": [{}], "page": {"totalElements": 3}}

    monkeypatch.setattr(client, "_get", fake_get)

    stats = client.get_dashboard_stats()

    assert stats == {
        "integrations": 3,
        "enrollments": 3,
        "auth_attempts_24h": 1234,
        "auth_failed_24h": 12,
    }
    assert calls, "expected Admin API calls"
    assert all(int(p.get("size", 0)) <= ADMIN_API_MAX_PAGE_SIZE for _, p in calls)
    auth_calls = [p for path, p in calls if path == "/api/v1/auth-attempts"]
    assert [p.get("status") for p in auth_calls] == [None, "REJECTED", "EXPIRED"]
    assert all(p["size"] == 1 and "createdAfter" in p for p in auth_calls)


class TestTuiPageSizeCap:
  """The nine paginated TUI screens never use, restore or persist a size above 100."""

  @staticmethod
  def _screen(cls, height):
    screen = cls.__new__(cls)
    table = SimpleNamespace(size=SimpleNamespace(height=height))
    object.__setattr__(screen, "query_one", lambda *_args, **_kwargs: table)
    return screen

  @pytest.mark.parametrize("cls", PAGINATED_SCREENS, ids=lambda c: c.__name__)
  def test_viewport_rows_are_capped(self, cls):
    assert self._screen(cls, 500)._max_rows() == ADMIN_API_MAX_PAGE_SIZE
    assert self._screen(cls, 40)._max_rows() == 38

  @pytest.mark.parametrize("cls", PAGINATED_SCREENS, ids=lambda c: c.__name__)
  @pytest.mark.parametrize("saved", [500, "500", 1000])
  def test_saved_page_size_is_capped(self, cls, saved):
    config = {"pageSize": saved}
    assert self._screen(cls, 0)._get_saved_page_size(config) == ADMIN_API_MAX_PAGE_SIZE

  @pytest.mark.parametrize("cls", PAGINATED_SCREENS, ids=lambda c: c.__name__)
  def test_persisted_page_size_is_capped(self, cls, monkeypatch, tmp_path):
    monkeypatch.chdir(tmp_path)
    saved = {}

    class Config:
      def set(self, key, value):
        saved[key] = value

    screen = self._screen(cls, 0)
    screen.page_size = 500
    module = __import__(cls.__module__, fromlist=["save_config"])
    monkeypatch.setattr(module, "save_config", lambda *_args, **_kwargs: None)
    monkeypatch.setattr(type(screen), "app", SimpleNamespace(config=Config()), raising=False)

    screen._persist_page_size()

    assert saved["pageSize"] == ADMIN_API_MAX_PAGE_SIZE
