"""Run responsive and end-to-end Playwright checks against the local Docker demo."""
import os
import re
from datetime import datetime, timedelta
from pathlib import Path
from uuid import uuid4

from playwright.sync_api import expect, sync_playwright

from smoke import BASE


def no_horizontal_overflow(page):
    assert page.evaluate('document.documentElement.scrollWidth <= window.innerWidth'), page.url


def sign_in(page, username, password):
    page.goto(BASE + '/workspace/')
    page.get_by_placeholder('Enter your username').fill(username)
    page.locator('input[type=password]').fill(password)
    with page.expect_response(lambda response: response.url.endswith('/api/auth/login'), timeout=45_000) as login:
        page.get_by_role('button', name='Sign in', exact=True).click()
    assert login.value.ok, f'Sign-in for {username} returned {login.value.status}'
    expect(page.get_by_role('heading', name='Documents', exact=True)).to_be_visible()


def public_pages(context):
    page = context.new_page()
    errors = []
    page.on('pageerror', lambda error: errors.append(str(error)))
    page.on('console', lambda message: errors.append(message.text)
            if message.type == 'error' and 'Content Security Policy' in message.text else None)
    assert page.goto(BASE + '/').status == 200
    expect(page.get_by_role('link', name='See how it works')).to_have_count(0)
    faq = page.get_by_text('What happens during review?', exact=True)
    faq.focus()
    faq.press('Enter')
    expect(faq.locator('xpath=..')).to_have_attribute('open', '')
    faq.press('Enter')
    expect(faq.locator('xpath=..')).not_to_have_attribute('open', '')
    for width in [320, 390, 768, 1024, 1440, 1600]:
        page.set_viewport_size({'width': width, 'height': 850})
        no_horizontal_overflow(page)
        assert page.locator('h1').evaluate('(element) => getComputedStyle(element).userSelect') == 'none'
        assert page.locator('h2').first.evaluate('(element) => getComputedStyle(element).userSelect') == 'none'
    assert page.goto(BASE + '/definitely-not-an-archivell-page').status == 404
    expect(page.get_by_role('heading', name='Page not found')).to_be_visible()
    page.goto(BASE + '/swagger-ui/index.html')
    expect(page).to_have_url(BASE + '/api-docs/')
    expect(page.get_by_role('heading', name=re.compile(r'^Archivell API'))).to_be_visible()
    assert not errors, errors
    page.close()


def sign_in_error(browser):
    page = browser.new_page()
    page.goto(BASE + '/workspace/')
    page.get_by_placeholder('Enter your username').fill('unknown-account')
    page.locator('input[type=password]').fill('Incorrect123!')
    page.get_by_role('button', name='Sign in', exact=True).click()
    expect(page.get_by_role('alert')).to_have_text('Check your username and password and try again.')
    page.close()


def workspace(browser):
    with browser.new_context(viewport={'width': 390, 'height': 850}, color_scheme='light') as admin_ctx, \
            browser.new_context(viewport={'width': 768, 'height': 850}) as editor_ctx, \
            browser.new_context(viewport={'width': 320, 'height': 850}) as viewer_ctx:
        admin, editor, viewer = [context.new_page() for context in (admin_ctx, editor_ctx, viewer_ctx)]
        sign_in(admin, 'admin', 'AdminDemo123!')
        sign_in(editor, 'editor', 'EditorDemo123!')
        sign_in(viewer, 'viewer', 'ViewerDemo123!')
        for page in [admin, editor, viewer]:
            no_horizontal_overflow(page)
        expect(viewer.get_by_role('button', name='Upload document')).to_have_count(0)

        admin.get_by_role('link', name='Accounts').click()
        no_horizontal_overflow(admin)
        form = admin.get_by_role('form', name='Add an account')
        username = form.get_by_placeholder('Choose a username')
        password = form.get_by_placeholder('At least 10 characters')
        role = form.get_by_role('combobox', name='Role')
        expiry = form.get_by_label('Access expires (optional)')
        assert username.bounding_box()['y'] < password.bounding_box()['y'] < role.bounding_box()['y'] < expiry.bounding_box()['y']
        admin.set_viewport_size({'width': 1280, 'height': 850})
        no_horizontal_overflow(admin)
        assert abs(username.bounding_box()['y'] - password.bounding_box()['y']) < 1
        assert abs(role.bounding_box()['y'] - expiry.bounding_box()['y']) < 1
        admin.get_by_role('button', name='Use dark theme').click()
        expect(admin.locator('html')).to_have_attribute('data-theme', 'dark')
        admin.set_viewport_size({'width': 390, 'height': 850})
        role.press('ArrowDown')
        expect(admin.get_by_role('option', name='Viewer')).to_be_visible()
        role.press('Escape')
        expect(role).to_have_attribute('aria-expanded', 'false')
        role.click()
        admin.get_by_role('option', name='Admin', exact=True).click()
        expect(form.get_by_text('Admin accounts have no expiry.')).to_be_visible()
        expect(expiry).to_have_count(0)
        role.click()
        admin.get_by_role('option', name='Viewer', exact=True).click()
        expect(expiry).to_be_visible()
        role_top = role.bounding_box()['y']
        username.fill('ADMIN')
        expect(admin.get_by_text('Username already in use or reserved.')).to_be_visible()
        assert abs(role.bounding_box()['y'] - role_top) < 1
        expect(admin.get_by_role('button', name='Add account')).to_be_disabled()
        name = 'browser' + uuid4().hex[:12]
        username.fill(name)
        expect(admin.get_by_text('Username available.')).to_be_visible()
        admin.get_by_placeholder('At least 10 characters').fill('Browser123!')
        admin.locator('input[type=datetime-local]').fill((datetime.now() + timedelta(hours=1)).strftime('%Y-%m-%dT%H:%M'))
        admin.get_by_role('button', name='Add account').click()
        expect(admin.get_by_text(f'{name} was created.')).to_be_visible()
        admin.get_by_role('button', name=f'Deactivate {name}').click()
        admin.get_by_label(f'Type {name} to confirm').fill(name)
        admin.get_by_label('Your admin password', exact=True).fill('AdminDemo123!')
        admin.get_by_role('button', name='Deactivate account', exact=True).click()
        expect(admin.get_by_text(f'{name} was deactivated.')).to_be_visible()

        title = 'Browser verification ' + uuid4().hex[:10]
        document_name = re.compile(re.escape(title))
        editor.get_by_role('button', name='Upload document').click()
        upload = editor.get_by_role('dialog')
        upload.get_by_label('Title').fill(title)
        upload.get_by_label('File', exact=True).set_input_files({
            'name': 'initial.txt', 'mimeType': 'text/plain', 'buffer': b'First publication',
        })
        upload.get_by_role('button', name='Upload', exact=True).click()
        revision = editor.get_by_role('dialog')
        revision.get_by_role('button', name='New version').click()
        revision.get_by_label('Replacement file').set_input_files({
            'name': 'second.txt', 'mimeType': 'text/plain', 'buffer': b'Second publication',
        })
        revision.get_by_role('button', name='Submit for approval').click()
        expect(revision.get_by_text('Version 2', exact=True)).to_be_visible()
        revision.get_by_role('button', name='Close', exact=True).click()

        admin.get_by_role('link', name='Approvals').click()
        admin.get_by_role('link', name=document_name).click()
        review = admin.get_by_role('dialog')
        review.get_by_role('button', name='Approve and publish').click()
        expect(review.get_by_role('button', name='Approve and publish')).to_have_count(0)

        viewer.get_by_role('searchbox', name='Search documents').fill(title)
        viewer.get_by_role('link', name=document_name).click()
        details = viewer.get_by_role('dialog')
        expect(details.get_by_text('Version 2', exact=True)).to_be_visible()
        expect(details.get_by_role('button', name='New version')).to_have_count(0)
        no_horizontal_overflow(viewer)
        with viewer.expect_download() as file:
            details.get_by_role('button', name='Download').first.click()
        assert Path(file.value.path()).read_bytes() == b'Second publication'
        details.get_by_role('button', name='Close').click()

        viewer_ctx.set_offline(True)
        expect(viewer.get_by_text('You’re offline. Reconnecting when available…')).to_be_visible()
        viewer_ctx.set_offline(False)
        expect(viewer.get_by_text('You’re offline. Reconnecting when available…')).to_have_count(0)

        review.get_by_role('button', name='Delete document').click()
        review.get_by_role('button', name='Delete document').click()
        expect(review).to_have_count(0)
        admin.get_by_role('link', name='Audit log').click()
        expect(admin.get_by_role('heading', name='Audit log')).to_be_visible()
        admin.get_by_role('link', name='My account', exact=False).click()
        expect(admin.get_by_label('Current password', exact=True)).to_be_visible()
        if os.getenv('DMS_TEST_LAST_ADMIN') == '1':
            admin.get_by_role('button', name='Deactivate my account').click()
            expect(admin.get_by_text('Another active admin must remain', exact=False)).to_be_visible()
            admin.get_by_label('Type admin to confirm').fill('admin')
            admin.get_by_placeholder('Enter your password').fill('AdminDemo123!')
            admin.get_by_role('button', name='Deactivate account', exact=True).click()
            expect(admin.get_by_role('alert')).to_have_text(
                'The workspace must keep an active admin. Create another admin account before deactivating this one.')
            admin.get_by_role('button', name='Cancel', exact=True).click()
        for page in [viewer, editor, admin]:
            page.get_by_role('button', name='Sign out', exact=True).click()
            expect(page.get_by_role('button', name='Sign in', exact=True)).to_be_visible()


if __name__ == '__main__':
    expect.set_options(timeout=30_000)
    with sync_playwright() as playwright:
        engine = os.getenv('DMS_BROWSER', 'chromium')
        with getattr(playwright, engine).launch(channel=os.getenv('DMS_BROWSER_CHANNEL')) as browser:
            with browser.new_context(reduced_motion='reduce') as context:
                public_pages(context)
            sign_in_error(browser)
            workspace(browser)
    print(f'Playwright {engine} responsive and end-to-end tests passed')
