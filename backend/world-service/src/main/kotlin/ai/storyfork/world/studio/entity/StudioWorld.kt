package ai.storyfork.world.studio.entity

import jakarta.persistence.*
import java.util.UUID
import java.time.Instant

@Entity
@Table(name="world", schema="worldstudio")
class StudioWorld(
    @Id var id: UUID = UUID.randomUUID(),
    @Column(name="owner_subject", nullable=false) val ownerSubject: UUID,
    @Column(name="current_revision_id") var currentRevisionId: UUID? = null,
    @Column(name="created_at", nullable=false) val createdAt: Instant = Instant.now(),
    /** 세계관 단위 공개 범위(private|public). 기본은 비공개다(DEC-45). */
    @Column(columnDefinition="text", nullable=false) var visibility: String = "private",
    /** 공개 목록 필터용 장르 코드. 미지정은 null이다. */
    @Column(columnDefinition="text") var genre: String? = null,
    /** 마지막으로 공개된 시각. 비공개이면 null이다. */
    @Column(name="published_at") var publishedAt: Instant? = null,
    /** 소유자가 올린 표지 이미지의 객체 저장소 키(V7). 표지가 없으면 null이며 [coverContentType]과 함께 있거나 함께 없다. */
    @Column(name="cover_object_key", columnDefinition="text") var coverObjectKey: String? = null,
    /** 표지 이미지 형식(image/png·image/jpeg·image/webp). 업로드 바이트의 시그니처가 정한다. */
    @Column(name="cover_content_type", columnDefinition="text") var coverContentType: String? = null,
    @Column(name="owner_metadata_version", nullable=false) var ownerMetadataVersion: Long = 0,
    /** 소유자가 지운 시각(V9). 값이 있으면 소유자 조회·편집과 공개 조회가 모두 이 세계관이 없는 것으로 다룬다. 데이터는 지우지 않는다. */
    @Column(name="deleted_at") var deletedAt: Instant? = null,
    /** 운영자가 공개 세계관 경로에서 숨긴 세계관이다(V17). 소유자 조회·연결된 소설 위키·Fork 이어받기에는 영향이 없다. */
    @Column(nullable=false) var restricted: Boolean = false,
    /** 마지막 제한 변경 시도 식별자(D7 CAS). 늦은 4xx 되돌림은 이 값이 같을 때만 한다. */
    @Column(name="restriction_change_id") var restrictionChangeId: UUID? = null,
    @Column(name="restriction_changed_at") var restrictionChangedAt: Instant? = null,
    /** Content outbox 미저장 시 idempotency 키. 저장 성공 시 null. */
    @Column(name="restriction_notify_key", columnDefinition="text") var restrictionNotifyKey: String? = null,
)
