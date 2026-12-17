[appendix]
== Indexes

<#if doc.indexes?has_content>
    [%header,cols="3,2,1,2,2,1,3"]
    |===
    |Name|Type|Entity|Labels / Types|Properties|Read count|Options

    <#list doc.indexes as idx>
        |`${idx.name}`|${idx.type}|${idx.target.kind}|${idx.target.names?join(", ")}|${idx.properties?join(", ")}|${idx.readCount}|${idx.indexConfig!""}
    </#list>
    |===

<#else>
    No indexes collected (may require elevated privileges).

</#if>
[appendix]
== Constraints

<#if doc.constraints.values()?has_content>
    [%header,cols="3,2,1,2,2"]
    |===
    |Name|Type|Entity|Labels / Types|Properties

    <#list doc.constraints.values() as c>
        |`${c.name}`|${c.type}|${c.target.kind}|${c.target.names?join(", ")}|${c.properties?join(", ")}
    </#list>
    |===

<#else>
    No constraints collected (may require elevated privileges).

</#if>
