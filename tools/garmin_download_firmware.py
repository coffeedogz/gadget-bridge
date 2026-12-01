#!/usr/bin/env python3
"""Show and optionally download Garmin firmware updates.

Examples:
    python garmin_download_firmware.py GarminDevice.xml
    python garmin_download_firmware.py --download-folder target_folder GarminDevice.xml
"""

from __future__ import annotations

import argparse
import base64
import binascii
import hashlib
import json
import locale
import os
import re
import sys
import tempfile
import uuid
import xml.etree.ElementTree as ET
from dataclasses import dataclass, field
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.parse import urlsplit, urlunsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener

OMT_GLOBAL = "https://omt.garmin.com/"
OMT_CHINA = "https://omt.garmin.cn/"
USER_AGENT = "garmin-download-firmware/1.0"
CLIENT_DEFAULTS = {
    "name": "express",
    "version": "7.29.1.0",
    "platform": "Windows",
    "platform_version": "10.0.19045.0",
}
CHUNK_SIZE = 1024 * 1024


class UpdateLookupError(Exception):
    """An update lookup, response, or download could not be completed."""


@dataclass
class DeviceInfo:
    description: str = ""
    part_number: str = ""
    software_version: str = ""
    installed_versions: dict[str, str] = field(default_factory=dict)


@dataclass
class UpdateOffer:
    part_number: str
    name: str
    version: str
    installed_version: str | None
    install_path: str
    filename: str
    download_url: str
    md5: str
    size: int | None
    severity: str
    changes: list[str]
    is_reinstall: bool
    restart_required: bool
    is_beta: bool


def _arguments() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="Check Garmin for software updates and conditionally download them.",
        epilog=("Example: python tools/garmin_download_firmware.py "
                "GarminDevice.xml --download-folder firmware"),
    )
    parser.add_argument("garmin_device_xml", type=Path, help="path to GarminDevice.xml")
    parser.add_argument("--reinstalls", action="store_true", help="include reinstall offers")
    parser.add_argument(
        "--environment", type=str.lower, choices=("global", "china"), default="global",
        help="Garmin service region (default: global)",
    )
    parser.add_argument("--locale", default=_default_locale(),
                        help="language used for Garmin's update information")
    parser.add_argument("--garmin-client-name", default=CLIENT_DEFAULTS["name"])
    parser.add_argument("--garmin-client-version", default=CLIENT_DEFAULTS["version"])
    parser.add_argument("--garmin-client-platform", default=CLIENT_DEFAULTS["platform"])
    parser.add_argument("--garmin-client-platform-version",
                        default=CLIENT_DEFAULTS["platform_version"])
    parser.add_argument(
        "--download-folder", type=Path,
        help="also download offered files beneath this folder, preserving device paths",
    )
    return parser


def _default_locale() -> str:
    candidates = [
        os.environ.get("LC_ALL"),
        os.environ.get("LC_MESSAGES"),
        os.environ.get("LANG"),
        locale.getlocale()[0],
    ]
    if sys.platform == "win32":
        try:
            import ctypes

            buffer = ctypes.create_unicode_buffer(85)
            if ctypes.windll.kernel32.GetUserDefaultLocaleName(buffer, 85):
                candidates.append(buffer.value)
            lcid = ctypes.windll.kernel32.GetUserDefaultUILanguage()
            if lcid in locale.windows_locale:
                candidates.append(locale.windows_locale[lcid])
        except Exception:
            pass
    for candidate in candidates:
        if candidate and candidate.upper() not in ("C", "POSIX"):
            value = candidate.split(".", 1)[0].split("@", 1)[0]
            if re.fullmatch(r"[A-Za-z]{2,3}[_-][A-Za-z]{2,4}", value):
                return value.replace("-", "_")
    return "en_US"


def _local_name(element: ET.Element) -> str:
    return element.tag.rsplit("}", 1)[-1]


def _child_text(parent: ET.Element | None, name: str) -> str:
    if parent is None:
        return ""
    for child in parent:
        if _local_name(child) == name and child.text:
            return child.text.strip()
    return ""


def _device_info(device_xml: bytes) -> DeviceInfo:
    root = ET.fromstring(device_xml)
    model = next((child for child in root if _local_name(child) == "Model"), None)
    raw_version = _child_text(model, "SoftwareVersion")
    try:
        version_number = int(raw_version)
    except ValueError:
        version = raw_version
    else:
        version = (f"{version_number // 100}.{version_number % 100:02d}"
                   if version_number else "")
    installed_versions = {}
    for element in root.iter():
        if _local_name(element) != "UpdateFile":
            continue
        part_number = _child_text(element, "PartNumber")
        version_element = next(
            (child for child in element if _local_name(child) == "Version"), None,
        )
        major = _child_text(version_element, "Major")
        minor = _child_text(version_element, "Minor")
        if part_number and major and minor:
            if minor.isdecimal():
                minor = f"{int(minor):02d}"
            installed_versions[part_number.casefold()] = f"{major}.{minor}"
    return DeviceInfo(
        description=_child_text(model, "Description"),
        part_number=_child_text(model, "PartNumber"),
        software_version=version,
        installed_versions=installed_versions,
    )


def _lower_keys(value):
    if isinstance(value, dict):
        return {str(key).lower(): _lower_keys(item) for key, item in value.items()}
    if isinstance(value, list):
        return [_lower_keys(item) for item in value]
    return value


def _text(value) -> str:
    return value.strip() if isinstance(value, str) else ""


def _offers(response: dict, include_reinstalls: bool,
            device: DeviceInfo) -> list[UpdateOffer]:
    response = _lower_keys(response)
    entries = response.get("updates") or []
    if not isinstance(entries, list):
        raise UpdateLookupError("Garmin returned an unexpected list of software updates.")

    offers = []
    for entry in entries:
        if not isinstance(entry, dict):
            continue
        installation = entry.get("installation") or {}
        deliverable = entry.get("deliverable") or {}
        if not isinstance(installation, dict) or not isinstance(deliverable, dict):
            continue
        filename = _text(installation.get("filename"))
        part_number = _text(entry.get("partnumber"))
        if not filename or part_number.upper().endswith("-META"):
            continue
        is_reinstall = bool(installation.get("isreinstall"))
        if is_reinstall and not include_reinstalls:
            continue
        raw_size = deliverable.get("sizeinbytes")
        try:
            size = int(raw_size) if raw_size is not None else None
        except (TypeError, ValueError):
            size = None
        if size is not None and size < 0:
            size = None
        notes = []
        for release_note in entry.get("releasenotes") or []:
            if not isinstance(release_note, dict):
                continue
            for change in release_note.get("changelog") or []:
                if (isinstance(change, str)
                        and change.strip().casefold() not in ("", "na", "n/a", "-")):
                    notes.append(change.strip())
        name = (_text(entry.get("productname")) or _text(entry.get("description"))
                or _text(entry.get("datatype")) or "Software update")
        install_path = _text(installation.get("path")).replace("\\", "/").strip("/")
        raw_version = (entry.get("displayversion") or entry.get("semanticversion")
                       or entry.get("version"))
        version = str(raw_version).strip() if raw_version is not None else ""
        primary = bool(entry.get("isprimaryfirmware"))
        installed_version = device.installed_versions.get(part_number.casefold())
        if (not installed_version and device.software_version
                and (primary or part_number.casefold() == device.part_number.casefold())):
            installed_version = device.software_version
        offers.append(UpdateOffer(
            part_number=part_number,
            name=name,
            version=version,
            installed_version=installed_version,
            install_path=install_path,
            filename=filename,
            download_url=(_text(deliverable.get("securedownloadurl"))
                          or _text(deliverable.get("downloadurl"))),
            md5=_text(deliverable.get("md5")),
            size=size,
            severity=_text(entry.get("severity")),
            changes=notes,
            is_reinstall=is_reinstall,
            restart_required=bool(installation.get("isrestartrequired")),
            is_beta="beta" in _text(entry.get("releasestate")).casefold(),
        ))
    return offers


def _size_text(size: int | None) -> str | None:
    if size is None:
        return None
    try:
        value = int(size)
    except (TypeError, ValueError):
        return None
    if value < 0:
        return None
    if value < 1024:
        return f"{value} bytes"
    for unit in ("KiB", "MiB", "GiB", "TiB"):
        value /= 1024
        if value < 1024 or unit == "TiB":
            return f"{value:.1f} {unit}"
    return None


def _format_results(response: dict, device: DeviceInfo,
                    updates: list[UpdateOffer]) -> str:
    lines = []
    if device.description:
        lines.append(f"Device: {device.description}")
    if device.software_version:
        lines.append(f"Current software: {device.software_version}")
    if "beta" in _text(_lower_keys(response).get("accesslevel")).casefold():
        lines.append("Garmin offers beta software for this device.")

    if not updates:
        lines.append("No software updates are available.")
        return "\n".join(lines) + "\n"

    lines.append(f"Software updates available: {len(updates)}")
    for update in updates:
        kind = "Reinstall" if update.is_reinstall else "Update"
        title = update.name
        suffix = f" — version {update.version}" if update.version else ""
        lines.append(f"\n{kind}: {title}{suffix}")
        if update.installed_version and (
            update.is_reinstall or update.installed_version != update.version
        ):
            lines.append(f"  Current version: {update.installed_version}")
        device_path = "/".join(part for part in (update.install_path, update.filename) if part)
        lines.append(f"  Device file: {device_path}")
        if update.download_url:
            lines.append(f"  Download URL: {update.download_url}")
        size = _size_text(update.size)
        if size:
            lines.append(f"  Download size: {size}")
        if update.severity and update.severity.casefold() != "unspecified":
            lines.append(f"  Importance: {update.severity.capitalize()}")
        if update.restart_required:
            lines.append("  A device restart may be required after installation.")
        if update.is_beta:
            lines.append("  Beta release")
        if update.changes:
            lines.append("  What's new:")
            lines.extend(f"    - {change}" for change in update.changes)
    return "\n".join(lines) + "\n"


def _download_target(root: Path, offer: UpdateOffer) -> Path:
    install_path = offer.install_path.replace("\\", "/").strip("/")
    parts = [part for part in install_path.split("/") if part and part != "."]
    filename = offer.filename
    destination = "/".join(parts + [filename])
    if (not filename or filename in (".", "..") or "/" in filename or "\\" in filename
            or any(part == ".." or ":" in part for part in parts + [filename])):
        raise UpdateLookupError(f"Refusing unsafe firmware destination: {destination}")

    root_path = root.resolve()
    target = root_path.joinpath(*parts, filename).resolve()
    try:
        target.relative_to(root_path)
    except ValueError as error:
        message = f"Refusing firmware destination outside the folder: {destination}"
        raise UpdateLookupError(message) from error
    return target


def _secure_download_url(url: str) -> str:
    parts = urlsplit(url)
    if parts.scheme.lower() == "http":
        return urlunsplit(("https", parts.netloc, parts.path, parts.query, parts.fragment))
    if parts.scheme.lower() != "https" or not parts.netloc:
        raise UpdateLookupError("Firmware downloads are allowed over HTTPS only.")
    return url


def _normalize_md5(value: str) -> str:
    value = value.strip()
    if re.fullmatch(r"[0-9a-fA-F]{32}", value):
        return value.lower()
    try:
        decoded = base64.b64decode(value, validate=True)
    except (binascii.Error, ValueError) as error:
        raise UpdateLookupError("Garmin returned an invalid firmware checksum.") from error
    if len(decoded) != 16:
        raise UpdateLookupError("Garmin returned an invalid firmware checksum.")
    return decoded.hex()


class _HTTPSRedirectHandler(HTTPRedirectHandler):
    def redirect_request(self, request, file, code, message, headers, new_url):
        if urlsplit(new_url).scheme.lower() != "https":
            raise URLError("Refusing an insecure download redirect")
        return super().redirect_request(request, file, code, message, headers, new_url)


def _http_open(request: Request, timeout: int):
    return build_opener(_HTTPSRedirectHandler()).open(request, timeout=timeout)


def _show_download_progress(filename: str, downloaded_size: int,
                            total_size: int | None) -> None:
    downloaded = _size_text(downloaded_size)
    if total_size is not None and total_size > 0:
        percentage = min(100, downloaded_size * 100 // total_size)
        progress = f"{percentage:3d}% ({downloaded}/{_size_text(total_size)})"
    else:
        progress = downloaded
    sys.stderr.write(f"\rDownloading {filename}: {progress}")
    sys.stderr.flush()


def _fetch_offer(offer: UpdateOffer, target: Path) -> Path:
    if not offer.download_url:
        raise UpdateLookupError(f"Garmin supplied no download address for {offer.filename}.")
    if not offer.md5:
        raise UpdateLookupError(
            f"Garmin supplied no checksum for {offer.filename}; not downloaded."
        )
    expected_md5 = _normalize_md5(offer.md5)
    url = _secure_download_url(offer.download_url)
    request = Request(url, headers={"Accept": "*/*", "User-Agent": USER_AGENT})
    digest = hashlib.md5()
    downloaded_size = 0
    partial = None
    progress_started = False
    try:
        with tempfile.NamedTemporaryFile(
            mode="wb", prefix=target.name + ".", suffix=".part",
            dir=target.parent, delete=False,
        ) as output:
            partial = Path(output.name)
            with _http_open(request, timeout=300) as response:
                _show_download_progress(offer.filename, downloaded_size, offer.size)
                progress_started = True
                while chunk := response.read(CHUNK_SIZE):
                    output.write(chunk)
                    digest.update(chunk)
                    downloaded_size += len(chunk)
                    _show_download_progress(offer.filename, downloaded_size, offer.size)
        if offer.size is not None and downloaded_size != offer.size:
            raise UpdateLookupError(
                f"Downloaded {offer.filename} has an unexpected file size; it was not saved."
            )
        if digest.hexdigest() != expected_md5:
            raise UpdateLookupError(
                f"Downloaded {offer.filename} failed its checksum; it was not saved."
            )
        partial.replace(target)
    except (OSError, HTTPError, URLError) as error:
        if partial is not None:
            partial.unlink(missing_ok=True)
        if isinstance(error, HTTPError):
            raise UpdateLookupError(
                f"Could not download {offer.filename} (HTTP {error.code})."
            ) from error
        raise UpdateLookupError(f"Could not download {offer.filename}.") from error
    except UpdateLookupError:
        if partial is not None:
            partial.unlink(missing_ok=True)
        raise
    finally:
        if progress_started:
            sys.stderr.write("\n")
            sys.stderr.flush()
    return target


def _download_updates(folder: Path, updates: list[UpdateOffer]) -> list[Path]:
    if not updates:
        return []
    root = folder.resolve()
    targets = [_download_target(root, update) for update in updates]
    root.mkdir(parents=True, exist_ok=True)
    downloaded = []
    for update, target in zip(updates, targets):
        target.parent.mkdir(parents=True, exist_ok=True)
        path = _fetch_offer(update, target)
        downloaded.append(path)
    return downloaded


def _request_updates(device_xml: bytes, args) -> dict:
    host = OMT_CHINA if args.environment == "china" else OMT_GLOBAL
    endpoint = host + "api/device-software/v1/updates"
    if args.reinstalls:
        endpoint += "?filter=all"
    locale_tag = args.locale.replace("_", "-")
    payload = {
        "garminDeviceXml": device_xml.decode("utf-8"),
        "isUserInteractive": True,
        "clientInfo": {},
    }
    body = json.dumps(payload, separators=(",", ":")).encode("utf-8")
    request = Request(endpoint, data=body, method="POST", headers={
        "Accept": "application/json",
        "Accept-Language": locale_tag,
        "Content-Type": "application/json; charset=utf-8",
        "Garmin-Client-Name": args.garmin_client_name,
        "Garmin-Client-Version": args.garmin_client_version,
        "Garmin-Client-Platform": args.garmin_client_platform,
        "Garmin-Client-Platform-Version": args.garmin_client_platform_version,
        "Garmin-Client-SessionId": str(uuid.uuid4()),
        "Garmin-Client-LocaleCode": locale_tag,
        "User-Agent": USER_AGENT,
    })
    try:
        with _http_open(request, timeout=60) as response:
            result = json.loads(response.read().decode("utf-8"))
    except HTTPError as error:
        raise UpdateLookupError(f"Garmin's update check failed (HTTP {error.code}).") from error
    except URLError as error:
        raise UpdateLookupError("Could not reach Garmin's update service.") from error
    except (UnicodeError, json.JSONDecodeError) as error:
        raise UpdateLookupError("Garmin returned an unreadable update response.") from error
    if not isinstance(result, dict):
        raise UpdateLookupError("Garmin returned an unexpected update response.")
    return _lower_keys(result)


def main(argv: list[str] | None = None) -> int:
    args = _arguments().parse_args(argv)
    try:
        device_xml = args.garmin_device_xml.read_bytes()
        device = _device_info(device_xml)
        response = _request_updates(device_xml, args)
        updates = _offers(response, args.reinstalls, device)
        output = _format_results(response, device, updates)
        print(output, end="", flush=True)
        downloaded = []
        if args.download_folder is not None:
            downloaded = _download_updates(args.download_folder, updates)
            if downloaded:
                folder = args.download_folder
                saved_output = f"\nSaved {len(downloaded)} file(s) under {folder}:\n"
                saved_output += "".join(
                    f"  {path.relative_to(folder.resolve())}\n" for path in downloaded
                )
                print(saved_output, end="")
        return 0
    except (OSError, ET.ParseError, UnicodeError, UpdateLookupError, ValueError) as error:
        print(f"Error: {error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
