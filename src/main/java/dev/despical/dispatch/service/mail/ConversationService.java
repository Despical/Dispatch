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
import dev.despical.dispatch.entity.mail.MailMessage;
import dev.despical.dispatch.entity.mail.OutboundMessage;
import dev.despical.dispatch.repository.mail.MailMessageRepository;
import dev.despical.dispatch.repository.mail.OutboundMessageRepository;

import jakarta.persistence.criteria.Predicate;

import lombok.RequiredArgsConstructor;

import org.jsoup.Jsoup;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Collects the other messages of a conversation by following the Message-ID,
 * In-Reply-To and References headers within a single mail account.
 *
 * @author Despical
 * <p>
 * Created at 05.12.2026
 */
@Service
@RequiredArgsConstructor
public class ConversationService {

    private static final Pattern MESSAGE_ID = Pattern.compile("<[^<>\\s]+>");
    private static final Pattern QUOTE_INTRO = Pattern.compile(
        "^(On .+wrote:|.+tarihinde.+yazdı:|-{2,} ?(Original Message|Forwarded message|Özgün İleti) ?-{2,})$",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final int MAX_ENTRIES = 100;
    private static final int MAX_IDS = 200;
    private static final int MAX_ROUNDS = 6;
    private static final int MAX_BODY = 8_000;

    private final MailAccessService access;
    private final MailMessageRepository messages;
    private final OutboundMessageRepository outbox;

    @Transactional(readOnly = true)
    public List<ThreadEntry> thread(Long actorId, Long messageId) {
        MailMessage anchor = access.message(actorId, messageId, MailAccessService.Action.VIEW);
        Long accountId = anchor.getAccount().getId();
        Set<String> ids = new LinkedHashSet<>(references(anchor));
        if (ids.isEmpty()) return List.of();

        Map<Long, MailMessage> related = new LinkedHashMap<>();
        Map<Long, OutboundMessage> sent = new LinkedHashMap<>();
        boolean ownsAccount = anchor.getAccount().getOwner().getId().equals(actorId);

        for (int round = 0; round < MAX_ROUNDS; round++) {
            int known = ids.size() + related.size() + sent.size();
            List<String> query = ids.stream().limit(MAX_IDS).toList();

            for (MailMessage candidate : findMessages(accountId, query)) {
                if (related.size() >= MAX_ENTRIES) break;
                Set<String> candidateIds = references(candidate);
                if (Collections.disjoint(candidateIds, ids)) continue;
                related.put(candidate.getId(), candidate);
                ids.addAll(candidateIds);
            }

            for (OutboundMessage candidate : outbox.findThreadCandidates(accountId, OutboundMessage.Status.SENT)) {
                if (sent.size() >= MAX_ENTRIES) break;
                if (!ownsAccount && !candidate.getCreatedBy().getId().equals(actorId)) continue;
                Set<String> candidateIds = parse(candidate.getInReplyTo(), candidate.getReferencesHeader());
                candidateIds.add(localMessageId(candidate));
                if (Collections.disjoint(candidateIds, ids)) continue;
                sent.put(candidate.getId(), candidate);
                ids.addAll(candidateIds);
            }

            if (ids.size() + related.size() + sent.size() == known) break;
        }

        Set<String> seen = new HashSet<>();
        if (anchor.getInternetMessageId() != null) seen.addAll(parse(anchor.getInternetMessageId()));
        List<MailMessage> received = new ArrayList<>();

        for (MailMessage message : related.values()) {
            if (message.getId().equals(anchor.getId())) continue;
            if (message.isTrashedFlag() && !anchor.isTrashedFlag()) continue;
            Set<String> own = parse(message.getInternetMessageId());
            if (!own.isEmpty() && !Collections.disjoint(own, seen)) continue;
            seen.addAll(own);
            received.add(message);
        }

        List<ThreadEntry> entries = new ArrayList<>();
        received.forEach(message -> entries.add(entry(message)));
        List<MailMessage> synced = new ArrayList<>(received);
        synced.add(anchor);

        for (OutboundMessage message : sent.values()) {
            if (seen.contains(localMessageId(message))) continue;
            if (synced.stream().anyMatch(copy -> isSyncedCopy(copy, message))) continue;
            entries.add(entry(message));
        }

        entries.sort(Comparator.comparing(ThreadEntry::date, Comparator.nullsFirst(Comparator.naturalOrder())));
        return entries;
    }

    private List<MailMessage> findMessages(Long accountId, List<String> ids) {
        Specification<MailMessage> specification = (root, ignored, builder) -> {
            List<Predicate> matches = new ArrayList<>();
            matches.add(root.get("internetMessageId").in(ids));
            matches.add(root.get("inReplyTo").in(ids));
            for (String id : ids) {
                String escaped = id.replace("!", "!!").replace("%", "!%").replace("_", "!_");
                matches.add(builder.like(root.get("referencesHeader"), "%" + escaped + "%", '!'));
            }
            return builder.and(
                builder.equal(root.get("account").get("id"), accountId),
                builder.or(matches.toArray(Predicate[]::new)));
        };
        return messages.findAll(specification,
            PageRequest.of(0, MAX_ENTRIES * 2, Sort.by(Sort.Direction.DESC, "receivedAt", "id"))).getContent();
    }

    private Set<String> references(MailMessage message) {
        return parse(message.getInternetMessageId(), message.getInReplyTo(), message.getReferencesHeader());
    }

    private static Set<String> parse(String... headers) {
        Set<String> ids = new LinkedHashSet<>();
        for (String header : headers) {
            if (header == null) continue;
            Matcher matcher = MESSAGE_ID.matcher(header);
            while (matcher.find()) ids.add(matcher.group());
        }
        return ids;
    }

    private static String localMessageId(OutboundMessage message) {
        return "<dispatch-" + message.getPublicId() + "@local.invalid>";
    }

    // Some providers replace the Message-ID on submission, so the copy in the Sent folder
    // is also recognised by its sender, subject, parent and send time.
    private boolean isSyncedCopy(MailMessage copy, OutboundMessage sent) {
        if (sent.getSentAt() == null || copy.getReceivedAt() == null || copy.getFromAddress() == null) return false;
        String address = sent.getAccount().getEmail().toLowerCase(Locale.ROOT);
        return copy.getFromAddress().toLowerCase(Locale.ROOT).contains(address)
            && Objects.equals(copy.getSubject(), sent.getSubject())
            && parse(copy.getInReplyTo()).equals(parse(sent.getInReplyTo()))
            && Duration.between(sent.getSentAt(), copy.getReceivedAt()).abs().toMinutes() < 5;
    }

    private ThreadEntry entry(MailMessage message) {
        String from = message.getFromAddress();
        boolean own = from != null && from.toLowerCase(Locale.ROOT)
            .contains(message.getAccount().getEmail().toLowerCase(Locale.ROOT));
        return new ThreadEntry(message.getId(), null, from, message.getRecipients(),
            body(message.getTextBody(), message.getSanitizedHtml()), message.getReceivedAt(), own,
            message.isReadFlag(), message.isStarredFlag());
    }

    private ThreadEntry entry(OutboundMessage message) {
        Instant date = message.getSentAt() == null ? message.getCreatedAt() : message.getSentAt();
        return new ThreadEntry(null, message.getPublicId(),
            message.getAccount().getDisplayName() + " <" + message.getAccount().getEmail() + ">",
            message.getRecipients(), body(message.getBodyText(), message.getBodyHtml()), date, true, true, false);
    }

    static String body(String text, String html) {
        String source = text != null && !text.isBlank() ? text
            : html == null ? "" : Jsoup.parse(html).body().wholeText();
        StringBuilder reply = new StringBuilder();
        for (String line : source.replace("\r", "").split("\n")) {
            String trimmed = line.strip();
            if (QUOTE_INTRO.matcher(trimmed).matches()) break;
            if (!trimmed.startsWith(">")) reply.append(line.stripTrailing()).append('\n');
        }
        String result = reply.toString().replaceAll("\n{3,}", "\n\n").strip();
        if (result.isEmpty()) result = source.strip();
        return result.length() <= MAX_BODY ? result : result.substring(0, MAX_BODY) + "…";
    }
}
