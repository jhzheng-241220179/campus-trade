import os


def launch_browser(playwright, headless=True):
    channel = os.getenv(
        "CAMPUSTRADE_BROWSER_CHANNEL",
        "chrome",
    ).strip().lower()

    supported_channels = {
        "chrome",
        "msedge",
        "chromium",
    }

    if channel not in supported_channels:
        raise ValueError(
            f"Unsupported browser channel: {channel}"
        )

    print(
        f"[INFO] Browser channel: {channel}"
    )

    return playwright.chromium.launch(
        channel=channel,
        headless=headless,
    )