import pytest
from simplon.manifest import context
from simplon.manifest.context import TaskRefused

from massif_estate import site


def test_a_site_lies_below_its_environment_also_with_hyphens_in_its_name(estate):
    assert site.selected().directory == estate.site


def test_an_environment_without_sites_has_a_directory_of_its_own_name(estate, monkeypatch):
    estate.manifest.write_text(estate.manifest.read_text() + "    lab-1: { backend: portainer, carrier: box-b, stack: l, "
                               "repository: { url: github.com/acme/estate, compose: c.yml } }\n")
    (estate.root / "deploy/lab-1").mkdir()
    monkeypatch.setenv(context.ENVIRONMENT_ENV, "lab-1")
    assert site.selected().directory == estate.root / "deploy/lab-1"


def test_a_site_without_a_directory_is_refused(estate, monkeypatch):
    monkeypatch.setenv(context.ENVIRONMENT_ENV, "prod-south")
    with pytest.raises(TaskRefused, match="deploy/prod/south"):
        site.selected()


@pytest.mark.parametrize("key", ["sites", "secrets", "ssh_key", "host_from", "unseal_key_from", "version_file"])
def test_a_missing_setting_is_named(estate, key):
    lines = [line for line in estate.manifest.read_text().splitlines(True) if not line.startswith(f"  {key}:")]
    estate.manifest.write_text("".join(lines))
    with pytest.raises(TaskRefused, match=f"estate: {key}"):
        site.selected()


def test_an_unknown_setting_is_refused(estate):
    estate.manifest.write_text(estate.manifest.read_text().replace("  sites: deploy\n", "  sites: deploy\n  sekrets: x\n"))
    with pytest.raises(TaskRefused, match="sekrets"):
        site.selected()


def test_a_secret_in_the_plain_file_is_refused_without_showing_it(estate):
    estate.plain.write_text(estate.plain.read_text() + "ACME_DNS_TOKEN=hidden-value\n")
    with pytest.raises(TaskRefused, match="ACME_DNS_TOKEN") as refused:
        site.selected().plain_values()
    assert "hidden-value" not in str(refused.value)


def test_the_container_route_is_refused(estate, monkeypatch):
    monkeypatch.setenv("DELIVERY_ROUTE", "inside")
    with pytest.raises(TaskRefused, match="DELIVERY_ROUTE=venv"):
        site.selected()
