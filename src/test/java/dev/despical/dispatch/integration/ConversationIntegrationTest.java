/*
 * Dispatch - A private webmail application.
 * Copyright (C) 2026 Berke Akçen
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */
package dev.despical.dispatch.integration;

import dev.despical.dispatch.dto.mail.MailDtos.ThreadEntry;
import dev.despical.dispatch.entity.mail.MailAccount;
import dev.despical.dispatch.entity.mail.MailFolder;
import dev.despical.dispatch.entity.mail.MailMessage;
import dev.despical.dispatch.entity.security.AdminUser;
import dev.despical.dispatch.repository.mail.MailAccountRepository;
import dev.despical.dispatch.repository.mail.MailFolderRepository;
import dev.despical.dispatch.repository.mail.MailMessageRepository;
import dev.despical.dispatch.repository.security.AdminUserRepository;
import dev.despical.dispatch.service.mail.ConversationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * @author Despical
 * <p>
 * Created at 05.12.2026
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext
class ConversationIntegrationTest extends PostgresIntegrationTestSupport {

    @Autowired
    AdminUserRepository admins;
    @Autowired
    MailAccountRepository accounts;
    @Autowired
    MailFolderRepository folders;
    @Autowired
    MailMessageRepository messages;
    @Autowired
    ConversationService conversations;

    @Test
    void followsReplyHeadersAcrossStoredMessages() {
        AdminUser owner = new AdminUser();
        owner.setEmail("conversation@example.test");
        owner.setDisplayName("Conversation Test");
        owner.setPasswordHash("not-used-by-this-test");
        owner = admins.saveAndFlush(owner);
        MailAccount account = new MailAccount();
        account.setOwner(owner);
        account.setDisplayName("Conversation");
        account.setEmail("me@example.test");
        account.setUsername("me");
        account.setImapHost("127.0.0.1");
        account.setImapPort(993);
        account.setSmtpHost("127.0.0.1");
        account.setSmtpPort(465);
        account.setEncryptedPassword("not-used-by-this-test");
        account.setActive(false);
        account = accounts.saveAndFlush(account);
        MailFolder folder = new MailFolder();
        folder.setAccount(account);
        folder.setFullName("INBOX");
        folder.setDisplayName("Inbox");
        folder = folders.saveAndFlush(folder);

        Long first = save(folder, 1, "<first_1%@example.test>", null, "First").getId();
        save(folder, 2, "<second@example.test>", "<first_1%@example.test>", "Second");
        save(folder, 3, "<third@example.test>", "<first_1%@example.test> <second@example.test>", "Third");
        save(folder, 4, "<firstX1Y@example.test>", null, "Unrelated");

        assertThat(conversations.thread(owner.getId(), first))
            .extracting(ThreadEntry::body)
            .containsExactly("Second", "Third");
    }

    private MailMessage save(MailFolder folder, long uid, String id, String references, String body) {
        MailMessage message = new MailMessage();
        message.setAccount(folder.getAccount());
        message.setFolder(folder);
        message.setUidValidity(1);
        message.setImapUid(uid);
        message.setInternetMessageId(id);
        message.setReferencesHeader(references);
        message.setSubject("Conversation");
        message.setFromAddress("them@example.test");
        message.setTextBody(body);
        message.setReceivedAt(Instant.EPOCH.plusSeconds(uid));
        return messages.saveAndFlush(message);
    }
}
