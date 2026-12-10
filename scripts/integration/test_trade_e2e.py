from pathlib import Path
from urllib.parse import urlencode

from playwright.sync_api import (
    sync_playwright,
    expect,
)

from client import CampusTradeClient

from fixtures import (
    connect_database,
    create_test_accounts,
)

from test_reservation import (
    check,
    cleanup,
)

from test_trade_response import (
    get_matching_queue,
)

from test_trade_query import (
    upload_test_image,
    get_test_image_path,
    cleanup_image,
)


# ==================================================
# 测试环境配置
# ==================================================

FRONTEND_URL = "http://127.0.0.1:5174"

PROJECT_ROOT = Path(__file__).resolve().parents[2]

ARTIFACT_DIR = (
    PROJECT_ROOT
    / "scripts"
    / "integration"
    / "artifacts"
)

DEFAULT_TIMEOUT = 20000

POLL_TIMEOUT = 22000


# ==================================================
# 浏览器辅助方法
# ==================================================

def create_page(browser):

    context = browser.new_context(
        viewport={
            "width": 1440,
            "height": 1000,
        },
        locale="zh-CN",
        timezone_id="Asia/Shanghai",
    )

    page = context.new_page()

    page.set_default_timeout(
        DEFAULT_TIMEOUT
    )

    # 自动接受预约、匹配和邀请操作的确认弹窗。
    page.on(
        "dialog",
        lambda dialog: dialog.accept()
    )

    return context, page


def product_url(product_id):

    return (
        f"{FRONTEND_URL}/products/"
        f"{product_id}"
    )


def login_page(
    page,
    account,
    product_id
):

    query = urlencode({
        "redirect": f"/products/{product_id}"
    })

    page.goto(
        f"{FRONTEND_URL}/login?{query}"
    )

    page.locator(
        "#login-email"
    ).fill(account.email)

    page.locator(
        "#login-password"
    ).fill(account.password)

    page.get_by_role(
        "button",
        name="登录",
        exact=True,
    ).click()

    expect(page).to_have_url(
        product_url(product_id),
        timeout=DEFAULT_TIMEOUT,
    )

    expect(
        page.get_by_role(
            "heading",
            name="商品预约与交易",
            exact=True,
        )
    ).to_be_visible(
        timeout=DEFAULT_TIMEOUT
    )

    print(
        f"[PASS] E01: {account.name} browser login"
    )


def click_button(page, name):

    button = page.get_by_role(
        "button",
        name=name,
        exact=True,
    )

    expect(button).to_be_visible(
        timeout=DEFAULT_TIMEOUT
    )

    expect(button).to_be_enabled(
        timeout=DEFAULT_TIMEOUT
    )

    button.click()


def expect_text(
    page,
    text,
    timeout=DEFAULT_TIMEOUT
):

    expect(
        page.get_by_text(
            text,
            exact=True,
        )
    ).to_be_visible(
        timeout=timeout
    )


def expect_heading(
    page,
    text,
    timeout=DEFAULT_TIMEOUT
):

    expect(
        page.get_by_role(
            "heading",
            name=text,
            exact=True,
        )
    ).to_be_visible(
        timeout=timeout
    )


# ==================================================
# E02：通过浏览器预约商品
# ==================================================

def test_reserve(
    seller_page,
    buyer_a_page,
    buyer_b_page
):

    click_button(
        buyer_a_page,
        "立即预约"
    )

    expect_text(
        buyer_a_page,
        "预约成功，等待后续安排"
    )

    click_button(
        buyer_b_page,
        "立即预约"
    )

    expect_text(
        buyer_b_page,
        "预约成功，等待后续安排"
    )

    expect(
        buyer_a_page.locator(
            ".queue-position strong"
        )
    ).to_have_text(
        "第 1 位"
    )

    # 第二位买家的排名以实际队列为准。
    # 不强制假设测试一定在优先期内执行完毕。
    expect(
        buyer_b_page.locator(
            ".queue-position"
        )
    ).to_be_visible()

    expect(
        seller_page.locator(
            ".buyer-count"
        )
    ).to_have_text(
        "当前 2 人预约",
        timeout=POLL_TIMEOUT
    )

    print(
        "[PASS] E02: Both buyers reserved through UI"
    )

    print(
        "[PASS] E02: Seller sees updated buyer count"
    )


# ==================================================
# E03-E04：发起匹配及邀请展示
# ==================================================

def test_start_matching(
    connection,
    seller_page,
    pages,
    accounts,
    product_id,
    seller_client,
):

    reservation = seller_client.get_reservation(
        product_id
    )

    round_id = reservation["roundId"]

    click_button(
        seller_page,
        "发起交易匹配"
    )

    expect_text(
        seller_page,
        "交易匹配中"
    )

    print(
        "[PASS] E03: Seller started matching through UI"
    )

    queue = get_matching_queue(
        connection,
        round_id
    )

    check(
        len(queue) == 2,
        "E03: Matching queue has two candidates"
    )

    buyer_pages = {
        accounts["buyer_a"].id:
            pages["buyer_a"],

        accounts["buyer_b"].id:
            pages["buyer_b"],
    }

    first = queue[0]

    second = queue[1]

    invited_page = buyer_pages[
        first["buyer_id"]
    ]

    waiting_page = buyer_pages[
        second["buyer_id"]
    ]

    # 不手动刷新，等待Vue组件自动轮询。
    expect_heading(
        invited_page,
        "你收到了交易邀请",
        timeout=POLL_TIMEOUT
    )

    expect(
        invited_page.locator(
            ".invitation-countdown strong"
        )
    ).not_to_have_text(
        "00:00"
    )

    expect(
        invited_page.get_by_role(
            "button",
            name="接受邀请",
            exact=True,
        )
    ).to_be_enabled()

    expect(
        invited_page.get_by_role(
            "button",
            name="拒绝邀请",
            exact=True,
        )
    ).to_be_enabled()

    expect_text(
        waiting_page,
        "交易匹配中",
        timeout=POLL_TIMEOUT
    )

    expect(
        waiting_page.get_by_role(
            "button",
            name="接受邀请",
            exact=True,
        )
    ).to_have_count(0)

    print(
        "[PASS] E04: Invited buyer receives invitation"
    )

    print(
        "[PASS] E04: Waiting buyer cannot respond"
    )

    return invited_page, waiting_page


# ==================================================
# E05：拒绝邀请及候补自动递补
# ==================================================

def test_decline(
    invited_page,
    waiting_page
):

    click_button(
        invited_page,
        "拒绝邀请"
    )

    expect(
        invited_page.get_by_role(
            "button",
            name="接受邀请",
            exact=True,
        )
    ).to_have_count(
        0,
        timeout=DEFAULT_TIMEOUT
    )

    expect_heading(
        waiting_page,
        "你收到了交易邀请",
        timeout=POLL_TIMEOUT
    )

    expect(
        waiting_page.locator(
            ".queue-position strong"
        )
    ).to_have_text(
        "第 1 位"
    )

    expect(
        waiting_page.get_by_role(
            "button",
            name="接受邀请",
            exact=True,
        )
    ).to_be_enabled()

    print(
        "[PASS] E05: First buyer declined through UI"
    )

    print(
        "[PASS] E05: Second buyer automatically promoted"
    )


# ==================================================
# E06：接受邀请及正式交易状态同步
# ==================================================

def expect_trade_panel(page, role):

    expect_heading(
        page,
        "正式交易",
        timeout=POLL_TIMEOUT
    )

    expect_text(
        page,
        "交易履约中",
        timeout=POLL_TIMEOUT
    )

    panel = page.locator(
        ".trade-panel"
    )

    expect(
        panel.get_by_text(
            role,
            exact=True,
        )
    ).to_be_visible()

    expect(
        panel.get_by_text(
            "履约中",
            exact=True,
        )
    ).to_be_visible()

    expect(
        panel.get_by_text(
            "¥ 99.00",
            exact=True,
        )
    ).to_be_visible()

    expect(
        panel.get_by_text(
            "履约截止时间",
            exact=True,
        )
    ).to_be_visible()

    expect(
        panel.locator(
            ".countdown-panel strong"
        )
    ).not_to_have_text(
        "00:00:00"
    )

    expect(
        page.locator(
            ".reservation-panel"
        )
    ).to_have_count(0)


def test_accept(
    seller_page,
    waiting_page
):

    click_button(
        waiting_page,
        "接受邀请"
    )

    # 不调用reload，验证外层页面自动切换。
    expect_trade_panel(
        waiting_page,
        "买家"
    )

    expect_trade_panel(
        seller_page,
        "卖家"
    )

    print(
        "[PASS] E06: Buyer accepted through UI"
    )

    print(
        "[PASS] E06: Buyer automatically entered trade page"
    )

    print(
        "[PASS] E06: Seller automatically entered trade page"
    )


# ==================================================
# E07：刷新页面后恢复交易数据及图片
# ==================================================

def expect_product_image(page):

    image = page.locator(
        ".main-image > img"
    )

    expect(image).to_be_visible()

    # 验证图片实际完成加载，
    # 而不是仅存在一个img标签。
    page.wait_for_function(
        """
        () => {
            const image =
                document.querySelector(
                    '.main-image > img'
                );

            return image
                && image.complete
                && image.naturalWidth > 0;
        }
        """,
        timeout=DEFAULT_TIMEOUT,
    )


def get_trade_number(page):

    panel = page.locator(
        ".trade-panel"
    )

    row = panel.locator(
        ".info-row"
    ).filter(
        has_text="交易编号"
    )

    return row.locator(
        "strong"
    ).inner_text()


def test_reload(
    seller_page,
    waiting_page
):

    seller_number = get_trade_number(
        seller_page
    )

    buyer_number = get_trade_number(
        waiting_page
    )

    check(
        seller_number == buyer_number,
        "E07: Both participants see same trade number"
    )

    seller_page.reload()

    expect_trade_panel(
        seller_page,
        "卖家"
    )

    expect_product_image(
        seller_page
    )

    waiting_page.reload()

    expect_trade_panel(
        waiting_page,
        "买家"
    )

    expect_product_image(
        waiting_page
    )

    check(
        get_trade_number(seller_page)
        == seller_number,
        "E07: Seller trade restored after reload"
    )

    check(
        get_trade_number(waiting_page)
        == buyer_number,
        "E07: Buyer trade restored after reload"
    )

    print(
        "[PASS] E07: Both participant pages restored"
    )

    print(
        "[PASS] E07: Product images loaded after reload"
    )


# ==================================================
# E08：非参与者失去商品访问权限
# ==================================================

def test_non_participant(
    invited_page
):

    # 首先验证页面自动停止展示非公开商品。
    expect_heading(
        invited_page,
        "无法查看商品",
        timeout=POLL_TIMEOUT
    )

    expect(
        invited_page.locator(
            ".trade-panel"
        )
    ).to_have_count(0)

    expect(
        invited_page.locator(
            ".main-image > img"
        )
    ).to_have_count(0)

    invited_page.reload()

    expect_heading(
        invited_page,
        "无法查看商品"
    )

    expect(
        invited_page.locator(
            ".trade-panel"
        )
    ).to_have_count(0)

    print(
        "[PASS] E08: Non-participant automatically denied"
    )

    print(
        "[PASS] E08: Non-participant remains denied after reload"
    )


# ==================================================
# 测试失败时保存页面截图
# ==================================================

def save_failure_screenshots(
    pages,
    product_id
):

    ARTIFACT_DIR.mkdir(
        parents=True,
        exist_ok=True
    )

    for name, page in pages.items():

        try:

            filename = (
                f"day29-{product_id}-{name}.png"
            )

            path = ARTIFACT_DIR / filename

            page.screenshot(
                path=str(path),
                full_page=True
            )

            print(
                f"[INFO] Failure screenshot: {path}"
            )

        except Exception as error:

            print(
                f"[WARN] Screenshot failed: {error}"
            )


# ==================================================
# 主程序
# ==================================================

def main():

    connection = connect_database()

    accounts = {}

    pages = {}

    contexts = []

    seller_client = None

    product_id = None

    image_path = None

    passed = False

    try:

        accounts = create_test_accounts(
            connection
        )

        # API仅用于准备测试商品及读取实际队列。
        seller_account = accounts["seller"]

        seller_client = CampusTradeClient(
            seller_account.name
        )

        seller_client.login(
            seller_account.email,
            seller_account.password,
        )

        title = (
            f"E2E Day29 product "
            f"{seller_account.id}"
        )

        product_id = seller_client.create_product({
            "title": title,

            "description":
                "Day29 browser automation test",

            "price": 99.00,

            "category": "OTHER",

            "conditionLevel": "GOOD",
        })

        print(
            f"[INFO] Test product: {product_id}"
        )

        image, _ = upload_test_image(
            seller_client,
            product_id
        )

        image_path = get_test_image_path(
            connection,
            product_id,
            image["id"]
        )

        seller_client.publish_product(
            product_id
        )

        print(
            "[PASS] Test product prepared"
        )

        with sync_playwright() as playwright:

            browser = __import__(
                "browser_config"
            ).launch_browser(
                playwright,
                headless=True,
            )

            try:

                for key in [
                    "seller",
                    "buyer_a",
                    "buyer_b",
                ]:

                    context, page = create_page(
                        browser
                    )

                    contexts.append(context)

                    pages[key] = page

                    # 登录前检查Vite代理是否确实指向
                    # 创建了本次测试商品的测试后端。
                    response = page.request.get(
                        f"{FRONTEND_URL}/api/products/"
                        f"{product_id}"
                    )

                    check(
                        response.status == 200,
                        "Frontend test proxy is reachable"
                    )

                    payload = response.json()

                    check(
                        payload.get("data", {}).get("title")
                        == title,
                        "Frontend proxy targets test backend"
                    )

                    login_page(
                        page,
                        accounts[key],
                        product_id,
                    )

                seller_page = pages["seller"]

                buyer_a_page = pages["buyer_a"]

                buyer_b_page = pages["buyer_b"]

                test_reserve(
                    seller_page,
                    buyer_a_page,
                    buyer_b_page,
                )

                (
                    invited_page,
                    waiting_page,
                ) = test_start_matching(
                    connection,
                    seller_page,
                    pages,
                    accounts,
                    product_id,
                    seller_client,
                )

                test_decline(
                    invited_page,
                    waiting_page,
                )

                test_accept(
                    seller_page,
                    waiting_page,
                )

                test_reload(
                    seller_page,
                    waiting_page,
                )

                test_non_participant(
                    invited_page
                )

                passed = True

            except Exception:

                save_failure_screenshots(
                    pages,
                    product_id
                )

                raise

            finally:

                for context in contexts:

                    context.close()

                browser.close()

    finally:

        if seller_client is not None:

            try:

                seller_client.logout()

            except Exception:

                pass

            finally:

                seller_client.close()

        try:

            if passed:

                cleanup(
                    connection,
                    accounts,
                    product_id,
                )

                cleanup_image(
                    image_path
                )

            else:

                connection.rollback()

                print(
                    "[INFO] Failed E2E test data retained"
                )

                print(
                    "[INFO] Product ID:",
                    product_id
                )

        finally:

            connection.close()

    print("\n" + "=" * 60)

    print(
        "ALL 8 DAY29 E2E TEST GROUPS PASSED"
    )

    print("=" * 60)


if __name__ == "__main__":
    main()