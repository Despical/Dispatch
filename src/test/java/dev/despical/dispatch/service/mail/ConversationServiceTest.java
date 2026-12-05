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
package dev.despical.dispatch.service.mail;

import dev.despical.dispatch.dto.mail.MailDtos.ThreadEntry;
import dev.despical.dispatch.entity.security.AdminUser;
import dev.despical.dispatch.entity.mail.MailAccount;
import dev.despical.dispatch.entity.mail.MailMessage;
import dev.despical.dispatch.entity.mail.OutboundMessage;
import dev.despical.dispatch.repository.mail.MailMessageRepository;
import dev.despical.dispatch.repository.mail.OutboundMessageRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * @author Despical
 * <p>
 * Created at 05.12.2026
 */
class ConversationServiceTest {

    private final MailAccessService access = mock(MailAccessService.class);
    private final MailMessageRepository messages = mock(MailMessageRepository.class);
    private final OutboundMessageRepository outbox = mock(OutboundMessageRepository.class);
    private final ConversationService service = new ConversationService(access, messages, outbox);
    private final AdminUser owner = new AdminUser();
    private final MailAccount account = new MailAccount();

    @BeforeEach
    void setUp() {
        owner.setId(42L);
        account.setId(5L);
        account.setOwner(owner);
        account.setEmail("me@example.com");
        account.setDisplayName("Me");
    }

    @Test
    @SuppressWarnings("unchecked")
    void returnsOwnAnswerAndTheFollowingReplyInOrder() {
        MailMessage question = message(1L, "<q@x>", null, null, "them@example.com", "Question", 0);
        OutboundMessage answer = answer("<q@x>", "My answer\n\nOn Monday them wrote:\n> Question", 60);
        String answerId = "<dispatch-" + answer.getPublicId() + "@local.invalid>";
        MailMessage followUp = message(2L, "<f@x>", answerId, "<q@x> " + answerId,
            "them@example.com", "Thanks\n> My answer", 120);
        MailMessage unrelated = message(3L, "<other@x>", null, null, "them@example.com", "Other", 30);
        when(access.message(42L, 1L, MailAccessService.Action.VIEW)).thenReturn(question);
        when(messages.findAll(any(Specification.class), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(followUp, question, unrelated)));
        when(outbox.findThreadCandidates(5L, OutboundMessage.Status.SENT)).thenReturn(List.of(answer));

        List<ThreadEntry> thread = service.thread(42L, 1L);

        assertThat(thread).extracting(ThreadEntry::body).containsExactly("My answer", "Thanks");
        assertThat(thread).extracting(ThreadEntry::own).containsExactly(true, false);
    }

    @Test
    @SuppressWarnings("unchecked")
    void showsASentFolderCopyOnlyOnceEvenWhenTheProviderRewroteItsId() {
        MailMessage question = message(1L, "<q@x>", null, null, "them@example.com", "Question", 0);
        OutboundMessage answer = answer("<q@x>", "My answer", 60);
        MailMessage copy = message(2L, "<rewritten@provider>", "<q@x>", "<q@x>", "me@example.com", "My answer", 61);
        when(access.message(42L, 1L, MailAccessService.Action.VIEW)).thenReturn(question);
        when(messages.findAll(any(Specification.class), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(question, copy)));
        when(outbox.findThreadCandidates(5L, OutboundMessage.Status.SENT)).thenReturn(List.of(answer));

        assertThat(service.thread(42L, 1L)).extracting(ThreadEntry::messageId).containsExactly(2L);
    }

    @Test
    void messageWithoutThreadHeadersHasNoConversation() {
        MailMessage lone = message(1L, null, null, null, "them@example.com", "Hi", 0);
        when(access.message(42L, 1L, MailAccessService.Action.VIEW)).thenReturn(lone);

        assertThat(service.thread(42L, 1L)).isEmpty();
        verifyNoInteractions(messages, outbox);
    }

    private MailMessage message(Long id, String messageId, String inReplyTo, String references,
                                String from, String body, long seconds) {
        MailMessage message = new MailMessage();
        message.setId(id);
        message.setAccount(account);
        message.setInternetMessageId(messageId);
        message.setInReplyTo(inReplyTo);
        message.setReferencesHeader(references);
        message.setFromAddress(from);
        message.setSubject("Re: Hello");
        message.setTextBody(body);
        message.setReceivedAt(Instant.EPOCH.plusSeconds(seconds));
        return message;
    }

    private OutboundMessage answer(String inReplyTo, String body, long seconds) {
        OutboundMessage message = new OutboundMessage();
        message.setId(10L);
        message.setPublicId(UUID.randomUUID());
        message.setAccount(account);
        message.setCreatedBy(owner);
        message.setSubject("Re: Hello");
        message.setInReplyTo(inReplyTo);
        message.setReferencesHeader(inReplyTo);
        message.setBodyText(body);
        message.setSentAt(Instant.EPOCH.plusSeconds(seconds));
        return message;
    }
}
